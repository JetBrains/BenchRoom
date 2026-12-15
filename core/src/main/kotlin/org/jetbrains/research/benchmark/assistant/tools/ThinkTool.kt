package org.jetbrains.research.benchmark.assistant.tools

import ai.koog.agents.core.tools.*
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.prompt.markdown.markdown
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable

/**
 * A tool that may be used for the model to think about something, by generating the request.
 * This tool does nothing and is only used for the model to express its thoughts.
 */
object ThinkTool : SimpleTool<ThinkTool.Args>(
    argsType = typeToken<Args>(),
    name = ThinkTool.NAME,
    description = markdown {
        +"This is a think tool - your scratchpad for anything!"
        newline()

        +"It will allow you to:"
        bulleted {
            item("collect your thoughts")
            item("validate that tool outputs align with your expectations")
            item("reason about next steps")
            item("reflect on whether you are still moving in the right direction")
            item("make notes about valuable insights you had")
            item("and many more...")
        }
        newline()

        +"Always end your thoughts by writing down three options of tools you could call next."
        +"And which one you think is the better option and why."
    }
) {
    @Serializable
    data class Args(
        @property:LLMDescription("A string with your thoughts.")
        val thought: String,
    )

    override suspend fun execute(args: Args): String {
        return args.thought
    }

    const val NAME = "think"
}