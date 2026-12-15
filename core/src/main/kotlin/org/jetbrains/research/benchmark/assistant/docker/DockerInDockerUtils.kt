package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.docker.content.Credentials.DOCKER_HUB_TOKEN
import org.jetbrains.research.benchmark.assistant.docker.content.Credentials.DOCKER_HUB_USERNAME

internal const val dockerImageCachePath = "/docker-cache.tar"

internal val dockerLoadCacheScript = """
    if [ -f "$dockerImageCachePath" ]; then
        docker load -i $dockerImageCachePath
    fi
""".trimIndent()

/**
 * Conditionally logs into Docker Hub at container startup using credentials from
 * the [DOCKER_HUB_TOKEN] and [DOCKER_HUB_USERNAME] environment variables.
 * No-ops silently if credentials are absent.
 */
internal val dockerHubLoginScript = """
    { set +x; } 2>/dev/null
    if [ -n "${DOCKER_HUB_TOKEN.shell}" ] && [ -n "${DOCKER_HUB_USERNAME.shell}" ]; then
      echo "${DOCKER_HUB_TOKEN.shell}" | docker login -u "${DOCKER_HUB_USERNAME.shell}" --password-stdin >/dev/null 2>&1 || true
    fi
    set -x
""".trimIndent()
