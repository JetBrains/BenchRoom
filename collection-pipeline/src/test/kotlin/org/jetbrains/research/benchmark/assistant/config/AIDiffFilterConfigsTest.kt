package org.jetbrains.research.benchmark.assistant.config

import io.mockk.mockk
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.AIDiffFilterConfig
import kotlin.test.Test

class AIDiffFilterConfigsTest {
    private val liteLLMOnly = AIDiffFilterConfig(enabled = true, prompt = "Does it fix a bug?", model = "opus-5-5")

    @Test
    fun `the same model builds on LiteLLM`() {
        liteLLMOnly.judge(mockk())
    }
}
