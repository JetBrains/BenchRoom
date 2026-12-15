package org.jetbrains.research.benchmark.assistant.util.testoutput

import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.shQuote
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Per-test-method results of `bazel test` commands, read from the JUnit XML files (`test.xml`, also
 * `shard_<n>_of_<m>/test.xml`) that Bazel writes under [testlogsDir] (relative to the working
 * directory, e.g. `bazel-testlogs`). Bazel's console output only reports whole targets.
 * `tests.cmd` commands print one `pkg.Class#method :: SUCCESSFUL` line per method instead; these are read from the output.
 */
class BazelTestCaseResults(private val testlogsDir: String) {

    /**
     * Runs [command] and returns its result together with the test methods this run executed
     * (`pkg.Class#method` → [TestCase]), or null if it is not a `bazel test` command or wrote no results.
     * A cached test result does not rewrite test.xml: then the command runs once more with `--nocache_test_results`.
     */
    suspend fun run(
        container: DockerContainer,
        command: String,
        workingDirectory: String? = null,
    ): Pair<CommandResult, Map<String, TestCase>?> {
        val result = container.run(command, workingDirectory)
        if (isTestsCmd(command)) return result to parseRunnerOutput(result.output).takeIf { it.isNotEmpty() }
        if (!isBazelTest(command)) return result to null
        container.lastRun(command)?.let { run -> resultsOf(container, run)?.let { return result to it } }
        val uncached = container.run(command.withBazelTestOption("--nocache_test_results"), workingDirectory)
        return uncached to container.lastRun(command.withBazelTestOption("--nocache_test_results"))?.let { resultsOf(container, it) }
    }

    /**
     * The test methods that [run] (an earlier command) executed, read from the test.xml files written while it ran,
     * or null if it wrote none (not a `bazel test` command, a cached result, or no test target built).
     * Files written later by another command are not read, so a result is never taken from a different run.
     */
    suspend fun resultsOf(container: DockerContainer, run: ContainerAction.Run): Map<String, TestCase>? {
        if (isTestsCmd(run.command)) {
            val output = checkNotNull(run.result) { "The output of '${run.command}' is only known while the container runs" }.output
            return parseRunnerOutput(output).takeIf { it.isNotEmpty() }
        }
        val labels = LABEL.findAll(run.command).map { it.value }.toList()
        val (start, end) = (run.startedAtMillis ?: return null) to (run.finishedAtMillis ?: return null)
        if (!isBazelTest(run.command) || labels.isEmpty()) return null
        val dirs = labels.joinToString(" ") { testlogsDirOf(it) }
        val offset = container.clockOffsetMillis()
        // A query, not part of the project's history.
        val xml = container.runWithoutRecord(
            "find -L $dirs -name test.xml -newermt @${seconds(start + offset)} ! -newermt @${seconds(end + offset)} 2>/dev/null" +
                " | while read -r f; do cat \"\$f\"; echo '$SEPARATOR'; done",
            run.workingDirectory,
            silent = true,
        ).output
        return parseTestXml(xml.split(SEPARATOR)).takeIf { it.isNotEmpty() }
    }

    private fun isBazelTest(command: String) = BAZEL_TEST.containsMatchIn(command) && LABEL.containsMatchIn(command)

    // The run's times are host times, the mtimes of test.xml container times.
    private suspend fun DockerContainer.clockOffsetMillis(): Long {
        val before = System.currentTimeMillis()
        val now = runWithoutRecord("date +%s%3N", silent = true).output.trim().toLongOrNull()
        return clockOffset(before, now ?: return 0, System.currentTimeMillis())
    }

    private fun seconds(millis: Long) = "${millis / 1000}.${(millis % 1000).toString().padStart(3, '0')}"

    private fun DockerContainer.lastRun(command: String): ContainerAction.Run? =
        actions.filterIsInstance<ContainerAction.Run>().lastOrNull { it.command == command }

    /** [command] restricted to one test method, as found by [run]. */
    fun commandFor(command: String, name: String, testCase: TestCase): String {
        if (isTestsCmd(command)) return command  // shortcut: tests.cmd runs the whole class, as the method syntax of --test is unverified
        // JUnit5BazelRunner selects `Class#method` as a method without parameters: a method with parameters is not found.
        if (testCase.hasParameters) return command
        val filter = "--test_filter=${shQuote(name)}"
        return if (TEST_FILTER.containsMatchIn(command)) command.replace(TEST_FILTER, Regex.escapeReplacement(filter))
        else command.withBazelTestOption(filter)
    }

    /** Main-repository labels live in `<testlogs>/<pkg>/<name>`, external ones in `<testlogs>/external/<canonical repo>/<pkg>/<name>`. */
    private fun testlogsDirOf(label: String): String {
        val repo = label.substringBefore("//").removePrefix("@")
        val target = label.substringAfter("//")
        val pkg = target.substringBefore(':')
        val name = if (':' in target) target.substringAfter(':') else pkg.substringAfterLast('/')
        val path = listOf(pkg, name).filter { it.isNotEmpty() }.joinToString("/")
        return if (repo.isEmpty()) "$testlogsDir/$path" else "$testlogsDir/external/$repo*/$path"
    }

    private fun String.withBazelTestOption(option: String) =
        BAZEL_TEST.find(this)?.let { replaceRange(it.range, "${it.value} $option") } ?: this

    companion object {
        private const val SEPARATOR = "<!-- end of test.xml -->"
        private val BAZEL_TEST = Regex("""\bbazel(?:\.cmd)?\s+test\b""")
        private val LABEL = Regex("""@?[\w.+~-]*//[\w/.+~-]*(?::[\w/.+~-]+)?""")
        private val TEST_FILTER = Regex("""--test_filter(?:=|\s+)\S+""")
        // Only as a command, not as an argument (`grep -q -- '--module' tests.cmd`).
        private val TESTS_CMD = Regex("""(?:^|[;&|(]\s*)(?:\S*/)?tests\.cmd\b""")
        private val RUNNER_LINE = Regex("""^(\S.*?#.+?) :: \[?(SUCCESSFUL|FAILED)]?\s*$""", RegexOption.MULTILINE)
        private val ANSI = Regex("""\u001B\[[0-9;]*m""")
        // The parentheses right after the method name; the invocation part (`[n] args`) may contain parentheses of its own.
        private val METHOD_PARAMETER_LIST = Regex("""^[^(\[]*(\([^()]*\))""")

        /**
         * Container clock minus host clock: 0 if the container's time lies between two host readings around it
         * (a local daemon shares the host's clock), otherwise (a remote DOCKER_HOST, a VM) measured from their midpoint,
         * off by at most half the round trip.
         */
        internal fun clockOffset(hostBefore: Long, container: Long, hostAfter: Long): Long =
            if (container in hostBefore..hostAfter) 0 else container - (hostBefore + hostAfter) / 2

        /**
         * Test methods of JUnit5TeamCityRunner output (`pkg.Class#method :: SUCCESSFUL|FAILED`); a method that failed in
         * any line is FAILING. Class-level lines (`pkg.Class#method > <classInitialization>`) and the runner's own checks are left out.
         */
        internal fun isTestsCmd(command: String) = TESTS_CMD.containsMatchIn(command.trim())

        internal fun parseRunnerOutput(output: String): Map<String, TestCase> {
            val results = mutableMapOf<String, TestCase>()
            for (match in RUNNER_LINE.findAll(output.replace(ANSI, ""))) {
                val (name, status) = match.destructured
                if (" > " in name || name.startsWith("JUnit5TeamCityRunner")) continue
                results.add(name.substringBefore('#'), name.substringAfter('#'), status == "FAILED")
            }
            return results
        }

        /** Test methods of JUnit XML documents; a method that failed in any document (shard, parameter) is FAILING, skipped ones are left out. */
        internal fun parseTestXml(documents: List<String>): Map<String, TestCase> {
            val results = mutableMapOf<String, TestCase>()
            val factory = DocumentBuilderFactory.newInstance()
            for (document in documents.map { it.trim() }.filter { it.isNotEmpty() }) {
                val root = runCatching { factory.newDocumentBuilder().parse(document.byteInputStream()) }.getOrNull() ?: continue
                val cases = root.getElementsByTagName("testcase")
                for (i in 0 until cases.length) {
                    val case = cases.item(i) as Element
                    if (case.getElementsByTagName("skipped").length > 0) continue
                    val failed = case.getElementsByTagName("failure").length > 0 || case.getElementsByTagName("error").length > 0
                    results.add(case.getAttribute("classname"), case.getAttribute("name"), failed)
                }
            }
            return results
        }

        /**
         * Keyed by `pkg.Class#method`, without the method's parameter list (`method(String)[1]` -> `method[1]`, `method()` -> `method`).
         * The invocation part of a parameterized test stays (`method.[3] /v1, /v1/models`, older runners: `[3] /v1, /v1/models`):
         * each invocation is its own F2P / P2P entry, as in the task list.
         */
        private fun MutableMap<String, TestCase>.add(className: String, name: String, failed: Boolean) {
            val withoutClass = name.removePrefix("$className.").trim()
            val parameterList = METHOD_PARAMETER_LIST.find(withoutClass)
            val method = parameterList?.let { withoutClass.replaceRange(it.groups[1]!!.range, "") } ?: withoutClass
            val key = if (className.isEmpty()) method else "$className#$method"
            val hasParameters = '[' in withoutClass || parameterList?.groups?.get(1)?.value?.let { it != "()" } == true
            val previous = this[key]
            this[key] = TestCase(
                result = if (failed || previous?.result == TestOutput.FAILING) TestOutput.FAILING else TestOutput.PASSING,
                hasParameters = hasParameters || previous?.hasParameters == true,
            )
        }
    }
}

/** A test method's result; [hasParameters]: it ran with a parameter list or an index, so it cannot be selected by `Class#method`. */
data class TestCase(val result: TestOutput, val hasParameters: Boolean = false)
