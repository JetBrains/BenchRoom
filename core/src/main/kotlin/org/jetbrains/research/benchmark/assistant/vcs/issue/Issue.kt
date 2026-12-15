package org.jetbrains.research.benchmark.assistant.vcs.issue

import org.jetbrains.research.benchmark.assistant.vcs.common.Comment

data class Issue(
    val id: String,
    val title: String,
    val body: String,
    val comments: List<Comment>,
    val tags: Set<String>
)