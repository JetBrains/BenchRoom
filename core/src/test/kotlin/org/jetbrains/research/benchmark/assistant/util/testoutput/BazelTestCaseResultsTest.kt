package org.jetbrains.research.benchmark.assistant.util.testoutput

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BazelTestCaseResultsTest {

    // Shape of a JUnit5BazelRunner test.xml, shortened.
    private val testXml = """
        <?xml version='1.0' encoding='UTF-8'?><testsuites><testsuite name="net.n3.nanoxml.StdXMLReaderTest" tests="4" failures="0" errors="1">
        <testcase name="documentIsLoadedFromJarEntry" classname="net.n3.nanoxml.StdXMLReaderTest" time="0"><system-out><![CDATA[Started: documentIsLoadedFromJarEntry(Path)]]></system-out></testcase>
        <testcase name="doctypeWithNonUrlSystemIdIsNotResolved" classname="net.n3.nanoxml.StdXMLReaderTest" time="0"><error message="Nested Exception">trace</error></testcase>
        <testcase name="parameterized(String)[1]" classname="net.n3.nanoxml.StdXMLReaderTest" time="0"/>
        <testcase name="ignored" classname="net.n3.nanoxml.StdXMLReaderTest" time="0"><skipped/></testcase>
        </testsuite></testsuites>
    """.trimIndent()

    @Test
    fun `test methods with failures and errors are failing, skipped ones are left out`() {
        assertEquals(
            mapOf(
                "net.n3.nanoxml.StdXMLReaderTest#documentIsLoadedFromJarEntry" to TestCase(TestOutput.PASSING),
                "net.n3.nanoxml.StdXMLReaderTest#doctypeWithNonUrlSystemIdIsNotResolved" to TestCase(TestOutput.FAILING),
                "net.n3.nanoxml.StdXMLReaderTest#parameterized[1]" to TestCase(TestOutput.PASSING, hasParameters = true),
            ),
            BazelTestCaseResults.parseTestXml(listOf(testXml, "", "not xml")),
        )
    }

    @Test
    fun `a method failing in one shard is failing`() {
        val pass = """<testsuites><testsuite><testcase name="m" classname="C"/></testsuite></testsuites>"""
        val fail = """<testsuites><testsuite><testcase name="m" classname="C"><failure/></testcase></testsuite></testsuites>"""
        val failing = mapOf("C#m" to TestCase(TestOutput.FAILING))
        assertEquals(failing, BazelTestCaseResults.parseTestXml(listOf(fail, pass)))
        assertEquals(failing, BazelTestCaseResults.parseTestXml(listOf(pass, fail)))
    }

    @Test
    fun `only a parameter list or an index marks a method as having parameters`() {
        val xml = """<testsuites><testsuite>
            <testcase name="plain()" classname="C"/><testcase name="injected(Path)" classname="C"/><testcase name="indexed[0]" classname="C"/>
            </testsuite></testsuites>"""
        assertEquals(
            mapOf(
                "C#plain" to TestCase(TestOutput.PASSING),
                "C#injected" to TestCase(TestOutput.PASSING, hasParameters = true),
                "C#indexed[0]" to TestCase(TestOutput.PASSING, hasParameters = true),
            ),
            BazelTestCaseResults.parseTestXml(listOf(xml)),
        )
    }

    @Test
    fun `each invocation of a parameterized test is its own entry`() {
        // Shape of the OpenAIApiTest test.xml of task 200575 on base 1aa8af5, shortened.
        val xml = """<testsuites><testsuite>
            <testcase name="testConnection.[1] , /models" classname="p.OpenAIApiTest"><failure/></testcase>
            <testcase name="testConnection.[2] /, /models" classname="p.OpenAIApiTest"/>
            <testcase name="testInvalidPort.[1] , /models" classname="p.OpenAIApiTest"/>
            <testcase name="parses(String)[1] a(b)" classname="p.OpenAIApiTest"/>
            </testsuite></testsuites>"""
        assertEquals(
            mapOf(
                "p.OpenAIApiTest#testConnection.[1] , /models" to TestCase(TestOutput.FAILING, hasParameters = true),
                "p.OpenAIApiTest#testConnection.[2] /, /models" to TestCase(TestOutput.PASSING, hasParameters = true),
                "p.OpenAIApiTest#testInvalidPort.[1] , /models" to TestCase(TestOutput.PASSING, hasParameters = true),
                "p.OpenAIApiTest#parses[1] a(b)" to TestCase(TestOutput.PASSING, hasParameters = true),
            ),
            BazelTestCaseResults.parseTestXml(listOf(xml)),
        )
    }

    @Test
    fun `invocations named without their method keep the invocation, and same names of two methods are one entry`() {
        // Older runners (phase 1) name an invocation `[n] args` only; the task list then has one entry for both methods.
        val xml = """<testsuites><testsuite>
            <testcase name="[1] , /models" classname="p.OpenAIApiTest"><failure/></testcase>
            <testcase name="[1] , /models" classname="p.OpenAIApiTest"/>
            <testcase name="[2] /(x), /models" classname="p.OpenAIApiTest"/>
            </testsuite></testsuites>"""
        assertEquals(
            mapOf(
                "p.OpenAIApiTest#[1] , /models" to TestCase(TestOutput.FAILING, hasParameters = true),
                "p.OpenAIApiTest#[2] /(x), /models" to TestCase(TestOutput.PASSING, hasParameters = true),
            ),
            BazelTestCaseResults.parseTestXml(listOf(xml)),
        )
    }

    @Test
    fun `command for one test method replaces or adds the test filter`() {
        val results = BazelTestCaseResults("out/bazel-testlogs")
        assertEquals(
            "./bazel.cmd test @community//a:b_test --test_filter='p.C#m' --jobs=4",
            results.commandFor("./bazel.cmd test @community//a:b_test --test_filter=p.C --jobs=4", "p.C#m", TestCase(TestOutput.PASSING)),
        )
        assertEquals(
            "cd /workspace && ./bazel.cmd test --test_filter='p.C\$Inner#m' //a:b_test",
            results.commandFor("cd /workspace && ./bazel.cmd test //a:b_test", "p.C\$Inner#m", TestCase(TestOutput.PASSING)),
        )
    }

    @Test
    fun `the test filter of a method name with quotes and spaces reaches bazel as one argument`() {
        val name = "p.C#it's a \"test\" \$HOME"
        val command = BazelTestCaseResults("out/bazel-testlogs").commandFor("printf '%s\\n' bazel test //a:b_test", name, TestCase(TestOutput.PASSING))
        val arguments = ProcessBuilder("bash", "-c", command).start().inputStream.bufferedReader().readLines()
        assertEquals(listOf("bazel", "test", "--test_filter=$name", "//a:b_test"), arguments)
    }

    @Test
    fun `the clock offset is zero for a shared clock and measured otherwise`() {
        assertEquals(0, BazelTestCaseResults.clockOffset(hostBefore = 1_000, container = 1_040, hostAfter = 1_100))
        assertEquals(60_000, BazelTestCaseResults.clockOffset(hostBefore = 1_000, container = 61_050, hostAfter = 1_100))
        assertEquals(-950, BazelTestCaseResults.clockOffset(hostBefore = 1_000, container = 100, hostAfter = 1_100))
    }

    @Test
    fun `a method with parameters keeps the suite command`() {
        val command = "./bazel.cmd test //a:b_test --test_filter=p.C"
        assertEquals(command, BazelTestCaseResults("out/bazel-testlogs").commandFor(command, "p.C#m", TestCase(TestOutput.FAILING, hasParameters = true)))
    }

    @Test
    fun `tests cmd is a run only as a command, not as an argument`() {
        listOf(
            "./tests.cmd --module m --test p.C",
            "cd /workspace && ./tests.cmd -Dintellij.build.test.patterns=p.C",
            "tests.cmd --module m",
            "(cd /workspace; /workspace/tests.cmd --module m)",
        ).forEach { assertTrue(BazelTestCaseResults.isTestsCmd(it), it) }
        listOf(
            "grep -q -- '--module' tests.cmd && echo yes",
            "cat /workspace/tests.cmd",
            "./bazel.cmd test //a:b_test",
        ).forEach { assertFalse(BazelTestCaseResults.isTestsCmd(it), it) }
    }

    @Test
    fun `tests cmd output gives one result per method`() {
        // Shape of JUnit5TeamCityRunner output from a large IDE test suite, shortened.
        val esc = "\u001B"
        val output = """
            org.rust.A#test one :: STARTED
            ${esc}[32morg.rust.A#test one :: SUCCESSFUL${esc}[0m
            org.rust.A#test two() :: FAILED
            org.rust.B#method > <classInitialization> :: FAILED
            JUnit5TeamCityRunner#assertNoUnhandledExceptions :: SUCCESSFUL
        """.trimIndent()
        assertEquals(
            mapOf("org.rust.A#test one" to TestCase(TestOutput.PASSING), "org.rust.A#test two" to TestCase(TestOutput.FAILING)),
            BazelTestCaseResults.parseRunnerOutput(output),
        )
    }
}
