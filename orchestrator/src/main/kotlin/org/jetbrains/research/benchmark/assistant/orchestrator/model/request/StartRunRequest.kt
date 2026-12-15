package org.jetbrains.research.benchmark.assistant.orchestrator.model.request

import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.RunPresetSections

interface StartRunRequest {
    fun toPipelineRunParameters(): PipelineRunParameters

    /**
     * The preset sections this run should be configured with, if the caller sent them inline. When absent
     * the named preset is copied instead. Either way the run's config is stored under `presetName`.
     */
    val config: RunPresetSections?
}
