package org.jetbrains.research.benchmark.assistant.util.testoutput

import com.github.dockerjava.core.DockerClientBuilder
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@Tag("docker")
class BazelTestCaseResultsDockerTest {
    private val containerService = DockerContainerService(dockerClient = DockerClientBuilder.getInstance().build())

    // Writes bazel-testlogs/pkg/t/test.xml with one test method named after --test_filter,
    // except for a "cached" result (file `cached` present, no --nocache_test_results), which writes nothing.
    private val fakeBazel = """
        mkdir -p /tmp/w && cat > /tmp/w/bazel.cmd <<'EOF'
        #!/bin/bash
        f=${'$'}(printf '%s\n' "${'$'}@" | sed -n "s/^--test_filter=//p" | tr -d "'")
        if [ -e cached ] && ! printf '%s\n' "${'$'}@" | grep -qx -- --nocache_test_results; then exit 0; fi
        mkdir -p bazel-testlogs/pkg/t
        echo "<testsuites><testsuite><testcase classname=\"C\" name=\"${'$'}f\"/></testsuite></testsuites>" > bazel-testlogs/pkg/t/test.xml
        EOF
        chmod +x /tmp/w/bazel.cmd
    """.trimIndent()

    @Test
    fun `results come from the run that wrote them, a cached run is repeated without the cache`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(DockerRuntimeConfigs.lightWeightConfig)
        try {
            val results = BazelTestCaseResults("bazel-testlogs")
            container.run(fakeBazel)
            fun lastRun() = container.actions.filterIsInstance<ContainerAction.Run>().last()

            container.run("./bazel.cmd test //pkg:t --test_filter=a", "/tmp/w")
            val runA = lastRun()
            assertEquals(mapOf("C#a" to TestCase(TestOutput.PASSING)), results.resultsOf(container, runA))

            // A later run on the same target rewrites test.xml: the earlier run has no results any more.
            container.run("./bazel.cmd test //pkg:t --test_filter=b", "/tmp/w")
            assertNull(results.resultsOf(container, runA))

            container.run("touch cached", "/tmp/w")
            val (_, cases) = results.run(container, "./bazel.cmd test //pkg:t --test_filter=a", "/tmp/w")
            assertEquals(mapOf("C#a" to TestCase(TestOutput.PASSING)), cases)
        } finally {
            containerService.removeOwnContainers()
        }
    }
}
