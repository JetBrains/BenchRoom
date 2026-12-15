package org.jetbrains.research.benchmark.assistant.util

import java.nio.file.Files
import java.nio.file.Paths

object Const {

    object Docker {
        const val DOCKER_CONTAINER_PREFIX = "benchmark-agent-container-"
        const val DOCKER_HEALTH_CHECK_PATH = "/tmp/project-setup-complete"
        const val DOCKER_INIT_SCRIPT_PATH = "/usr/local/bin/project-setup-init.sh"
    }

    object Environment {
        const val SECRET_CONFIG = "env.secret.properties"
    }

    object Memory {
        const val MEMORY_ROOT = "memory/"
    }

    val projectRoot: String
        get() {
            val codeSource = object {}.javaClass.protectionDomain.codeSource.location.toURI()
            var path = Paths.get(codeSource).parent.toAbsolutePath()
            while (path.parent != null) {
                if (listOf("settings.gradle", "settings.gradle.kts")
                        .any { Files.exists(path.resolve(it)) }
                ) {
                    return path.toString()
                }
                path = path.parent
            }
            error("Project root not found")
        }
}