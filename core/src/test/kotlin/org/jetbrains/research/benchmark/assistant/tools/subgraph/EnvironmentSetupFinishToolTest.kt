package org.jetbrains.research.benchmark.assistant.tools.subgraph

import kotlin.test.Test
import kotlin.test.assertEquals

class EnvironmentSetupFinishToolTest {

    @Test
    fun `root-level setup and build commands are concatenated, not replaced`() {
        val result = EnvironmentSetupFinishTool.Result(
            isRejected = false,
            setupCommands = mapOf("" to listOf("mvn install -DskipTests")),
            buildCommands = mapOf("" to listOf("mvn compile")),
        )

        assertEquals(
            mapOf("" to listOf("mvn install -DskipTests", "mvn compile")),
            result.initCommands(),
        )
    }

    @Test
    fun `commands of modules present in only one map are kept`() {
        val result = EnvironmentSetupFinishTool.Result(
            isRejected = false,
            setupCommands = mapOf("" to listOf("apt-get install -y libxml2"), "core" to listOf("mvn -pl core install")),
            buildCommands = mapOf("server" to listOf("mvn -pl server compile")),
        )

        assertEquals(
            mapOf(
                "" to listOf("apt-get install -y libxml2"),
                "core" to listOf("mvn -pl core install"),
                "server" to listOf("mvn -pl server compile"),
            ),
            result.initCommands(),
        )
    }
}
