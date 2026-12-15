package org.jetbrains.research.benchmark.assistant.vcs.commit

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.time.Instant

@Serializable
data class Commit(
    val repoOwner: String,
    val repoName: String,
    val sha: String,
    val message: String,
    val committedDate: Instant,
    val parentHashes: List<String>
){
    @Transient
    val logger = LoggerFactory.create(Commit::class)

    val id: String get() = "$repoOwner/$repoName@$sha"

    val title: String get() = message.lineSequence().first().trim()

    val description: String get() = message.substringAfter('\n', "").trim()

    override fun toString(): String = "Commit sha: $sha"
}