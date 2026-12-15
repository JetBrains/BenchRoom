package org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff

data class CodeChange(
    val title: String,
    val description: String,
    val diff: String,
)

sealed interface DiffVerdict {
    val passes: Boolean

    data class Decided(override val passes: Boolean, val reasoning: String) : DiffVerdict {
        override fun toString(): String = "${if (passes) "yes" else "no"}: $reasoning"
    }

    /** The model gave no parseable yes/no, so the change is rejected rather than let through unchecked. */
    data object Undecided : DiffVerdict {
        override val passes: Boolean = false
        override fun toString(): String = "no yes/no verdict"
    }
}
