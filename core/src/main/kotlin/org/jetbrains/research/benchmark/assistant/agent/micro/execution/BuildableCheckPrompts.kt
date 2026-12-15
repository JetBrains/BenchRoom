package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import ai.koog.prompt.markdown.markdown
import org.jetbrains.research.benchmark.assistant.tools.DockerCommandExecutor
import org.jetbrains.research.benchmark.assistant.tools.ThinkTool
import org.jetbrains.research.benchmark.assistant.tools.subgraph.EnvironmentSetupFinishTool

internal fun generateBuildableCheckPrompt(
    agentExplanation: String?,
): String = markdown {
    +"There is a project checked out for you in a docker container."
    +"To execute commands in this docker, you can use the ${DockerCommandExecutor.NAME} tool."
    +"You can use the ${ThinkTool.NAME} tool to think about the commands."
    br()
    agentExplanation?.let { explanation ->
        h3("Container-specific explanation:")
        +explanation
    }

    h1("Your task: Set up the project environment and verify the build")
    +"Set up the project environment and verify that the project can be built successfully."
    +"The goal is to ensure the project is buildable (compilation succeeds), not to run tests."

    h2("If setup commands were provided")
    +"Set up the project environment using the provided setup commands."
    +"Directly proceed with building the project."

    h2("If setup commands were not provided")
    +"Find the README and build system files to understand how to build the project."
    +"Execute the build command to verify compilation succeeds."

    h2("IMPORTANT NOTES")
    bulleted {
        item("Set default environment versions so that the build commands can be run without prefixing other commands.")
        item("For all languages and tools that required switching versions (e.g., via sdkman or uv), set the corresponding default version (e.g., sdk default java <version>) and verify it.")
        item("If you cannot set up the environment, reject.")
        item("Do not change the code of the project.")
        item("Focus on building/compiling the project, not running tests.")
        item("Build commands must be as simple as possible (e.g., ./gradlew build, mvn compile).")
        item("IMPORTANT: Always try to build the WHOLE project first using root-level commands (e.g., './gradlew build', 'mvn compile' from the project root).")
        item("Prefer root-level builds over module-specific builds whenever possible.")
        item("IMPORTANT: Make sure that you have run the EXACT build command before returning it to verify that it actually works.")
        item("DO NOT return commands like `./gradlew build` when you actually ran `source ~/.sdkman/bin/sdkman-init.sh && ./gradlew build` or `./gradlew build --quiet`. THE BUILD COMMAND MUST BE THE EXACT SAME.")
        item("In setupCommands, group commands by module. Use empty string \"\" for root-level or cross-module commands. Use the module name (e.g., \"core\") for module-specific commands.")
    }

    h1("Example of build results in finish tool")
    +"For a gradle project with multiple modules:"
    +"setupCommands: `{\"\": [\"./gradlew build\"]}`"
    br()
    +"For a maven project:"
    +"setupCommands: `{\"\": [\"mvn compile\"]}`"
    br()
    +"If there is a specific module (e.g., module `core`):"
    +"setupCommands: `{\"core\": [\"./gradlew :core:build\"]}`"
}

internal fun generateCleanBuildPrompt(
    setupResult: EnvironmentSetupFinishTool.Result,
): String = markdown {
    +"The project has been successfully built after applying patches."
    +"Now you need to clean the project to remove all build artifacts."
    br()

    h1("Your task: Clean the project")
    +"Run the appropriate clean command to remove build artifacts, compiled files, and caches."

    h2("Steps to follow")
    bulleted {
        item("Identify the correct clean command for the build system (e.g., './gradlew clean', 'mvn clean', 'make clean')")
        item("Run the clean command and verify it succeeds")
        item("Do NOT rebuild after cleaning - that will be done separately")
    }

    h2("Build system information")
    +"The following build commands were used (for reference only):"

    if (setupResult.buildCommands.isNotEmpty()) {
        setupResult.buildCommands.forEach { (module, commands) ->
            if (module.isEmpty()) {
                +"Root-level build commands:"
            } else {
                +"Module '$module' build commands:"
            }
            commands.forEach { command ->
                +"  - `$command`"
            }
        }
    } else {
        +"No specific build commands were provided."
    }

    h2("IMPORTANT NOTES")
    bulleted {
        item("Your job is ONLY to clean the project, NOT to rebuild it.")
        item("Do NOT run any build commands after cleaning.")
        item("Do NOT combine clean and build in a single command (e.g., avoid './gradlew clean build').")
        item("If the clean command fails, reject by setting isRejected=true.")
        item("In cleanCommands, list ONLY the clean command(s) that you ran.")
        item("The build will be performed separately after you finish.")
        item("Group commands by module if needed.")
        item("Use empty string \"\" for root-level or cross-module commands.")
    }

    h1("Example of clean commands to return")
    +"For a gradle project:"
    +"cleanCommands: `{\"\": [\"./gradlew clean\"]}`"
    br()
    +"For a maven project:"
    +"cleanCommands: `{\"\": [\"mvn clean\"]}`"
    br()
    +"For a make-based project:"
    +"cleanCommands: `{\"\": [\"make clean\"]}`"
}
