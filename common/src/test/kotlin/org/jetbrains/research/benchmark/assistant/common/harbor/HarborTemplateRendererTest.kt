package org.jetbrains.research.benchmark.assistant.common.harbor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HarborTemplateRendererTest {

    @Test
    fun `renderBash substitutes string placeholder`() {
        val result = HarborTemplateRenderer.renderBash("template-Dockerfile", mapOf("IMAGE_URL" to "ubuntu:22.04"))
        assertEquals("FROM ubuntu:22.04\n", result)
    }

    @Test
    fun `renderBash joins list values as bash-quoted args`() {
        val result = HarborTemplateRenderer.renderBash(
            "template-test.sh",
            mapOf(
                "TEST_FILES" to listOf("src/test/Foo.java"),
                "FAIL_TO_PASS_CMDS" to listOf("./gradlew test"),
                "PASS_TO_PASS_CMDS" to emptyList<String>(),
            )
        )
        assertTrue(result.contains("\"src/test/Foo.java\""))
        assertTrue(result.contains("\"./gradlew test\""))
    }

    @Test
    fun `renderBash preserves literal dollar-brace sequences from double-dollar`() {
        val result = HarborTemplateRenderer.renderBash(
            "template-test.sh",
            mapOf(
                "TEST_FILES" to emptyList<String>(),
                "FAIL_TO_PASS_CMDS" to emptyList<String>(),
                "PASS_TO_PASS_CMDS" to emptyList<String>(),
            )
        )
        assertTrue(result.contains("\${FAIL_TO_PASS[@]}"), "Expected bash array syntax to survive rendering")
    }

    @Test
    fun `renderBash writes a value that looks like a placeholder as it is`() {
        val result = HarborTemplateRenderer.renderBash(
            "template-test.sh",
            mapOf(
                "TEST_FILES" to emptyList<String>(),
                "FAIL_TO_PASS_CMDS" to listOf("cd \${PROJECT_DIR} && echo \$\$ \${TEST_FILES}"),
                "PASS_TO_PASS_CMDS" to emptyList<String>(),
            )
        )
        assertTrue(result.contains("FAIL_TO_PASS=( \"cd \${PROJECT_DIR} && echo \$\$ \${TEST_FILES}\" )"), result)
    }

    @Test
    fun `renderBash throws on unresolved placeholder`() {
        assertFailsWith<IllegalStateException> {
            HarborTemplateRenderer.renderBash("template-Dockerfile")
        }
    }

    @Test
    fun `renderToml substitutes string and formats tag set`() {
        val result = HarborTemplateRenderer.renderToml(
            "template-task.toml",
            mapOf("IMAGE_URL" to "ubuntu:22.04", "TAGS" to setOf("python", "django"))
        )
        assertTrue(result.contains("ubuntu:22.04"))
        assertTrue(result.contains("\"python\""))
        assertTrue(result.contains("\"django\""))
    }

    @Test
    fun `renderToml formats null tag set as empty array`() {
        val result = HarborTemplateRenderer.renderToml(
            "template-task.toml",
            mapOf("IMAGE_URL" to "ubuntu:22.04", "TAGS" to null)
        )
        assertTrue(result.contains("tags = []"))
    }
}
