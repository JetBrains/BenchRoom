package org.jetbrains.research.benchmark.assistant.docker

import java.nio.file.Paths
import kotlin.jvm.javaClass

internal object DockerRuntimeConfigs {
    val lightWeightImage = DockerImage.fromDockerfile(
        tag = "lightweight-test:latest",
        dockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/lightweight")!!.path),
    )

    val lightWeightConfig = DockerRuntimeConfig(lightWeightImage)

    val calculatorImage = DockerImage.fromDockerfile(
        tag = "calculator-test",
        dockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/calculator")!!.path),
        agentExplanation = "Contains the calculator project",
    )

    val calculatorConfig = DockerRuntimeConfig(calculatorImage)

    val sampleProjectImage = DockerImage.fromDockerfile(
        tag = "sample-project-test",
        dockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/sample-project")!!.path),
    )

    val sampleProjectConfig = DockerRuntimeConfig(sampleProjectImage)

    val claudeCodeImage = DockerImage.fromDockerfile(
        tag = "claudecode-test",
        dockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/claudecode")!!.path),
    )

    val claudeCodeConfig = DockerRuntimeConfig(claudeCodeImage)

    /** Docker in Docker, with a local repository at [DIND_SAMPLE_COMMIT] in `/root/sample-repo`. */
    val dindImage = DockerImage.fromDockerfile(
        tag = "dind-test",
        dockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/dind")!!.path),
        isDockerInDocker = true,
    )

    val dindConfig = DockerRuntimeConfig(dindImage, isDockerInDocker = true)

    const val DIND_SAMPLE_REPO = "/root/sample-repo"
    const val DIND_SAMPLE_COMMIT = "17b38e4c9ab13cf5c6da31a269dbb3c1c68240ac"
}

