package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import ai.koog.prompt.markdown.markdown
import org.jetbrains.research.benchmark.assistant.tools.DockerCommandExecutor
import org.jetbrains.research.benchmark.assistant.tools.ThinkTool

internal fun generateEnvironmentSetupPrompt(
    agentExplanation: String?,
    testSuitePaths: List<String>,
): String = markdown {
    +"There is a project checked out for you in a docker container."
    +"To execute commands in this docker, you can use the ${DockerCommandExecutor.NAME} tool."
    +"You can use the ${ThinkTool.NAME} tool to think about the commands."
    br()
    agentExplanation?.let { explanation ->
        h3("Container-specific explanation:")
        +explanation
    }

    h1("Your task: Set up the project environment and run all given test suites")
    +"Set up the project environment and run all of the following test suites:"
    bulleted {
        for (path in testSuitePaths) {
            item(path)
        }
    }
    +"The environment is considered set up as soon as all of these test suites pass."

    h2("If setup commands were provided")
    +"Set up the project environment using the provided setup commands."
    +"Directly proceed with running the test suites."

    h2("If setup commands were not provided")
    +"Find the README and build system files to understand how to build and run tests."
    +"Search for the listed test files to understand the test structure."

    h2("Always Set Installed SDKs as System-Wide Default")
    +"When installing a non-default version of a runtime or SDK (e.g. Java, Python, Node), always set it as the system-wide default immediately after installation using the appropriate mechanism:"
    bulleted {
        item("**For Debian/Ubuntu**: `update-alternatives --install` and `update-alternatives --set`")
        item("**For Alpine**: symlink the binaries under `/usr/bin/` or `/usr/local/bin/`")
        item("Set any required environment variables (`JAVA_HOME`, `JAVA21_HOME`, etc.) permanently via `docker commit --change \"ENV ...\"` or by writing to `/etc/environment`")
    }
    +"Never prefix individual test or build commands with `export VAR=...` to work around a missing global default — fix the default instead."

    h2("IMPORTANT NOTES")
    bulleted {
        item("Set default environment versions so that the test commands can be run without prefixing other commands.")
        item("For all languages and tools that required switching versions (e.g., via sdkman or uv), set the corresponding default version (e.g., sdk default java <version>) and verify it.")
        item("If you cannot set up the environment, reject.")
        item("Do not change the code of the project.")
        item("Try to avoid building the whole project!")
        item("All returned test suite names MUST follow the format: \"<module>:<package_name>.<TestSuiteName>\". If no module name exists, use only \"<package>.<TestSuiteName>\". AVOID ADDING TEST CASE NAMES.")
        item("Test commands must be as simple as possible. Start with just the test execution framework command (e.g., pytest, ./gradlew, mvn). Avoid extra flags unless strictly necessary.")
        item("**Every test command MUST compile the code it runs.** In the benchmark it is executed on its own, after an unknown patch has been applied to the production code, with NO separate build step beforehand. A command that only runs pre-built classes will execute stale bytecode and the task becomes unsolvable.")
        item("Therefore: use lifecycle commands that build as part of running (`mvn test -Dtest=...`, `./gradlew :module:test --tests ...`). Do NOT return a direct plugin goal such as `mvn surefire:test`, and do NOT return a hand-built invocation such as `java -cp ... org.testng.TestNG suite.xml` — neither compiles anything.")
        item("If a lifecycle command skips the tests, fix that with the project's own switch (a property, a profile, or a marker file) rather than dropping to a plugin goal. For example prefer `mvn test -Dtest=... -Dsome.skip.property=false` over `mvn surefire:test -Dtest=...`.")
        item("**For Maven, whenever you narrow the build with `-pl`, you MUST also pass `-am`.** The patch applied before your command runs may modify ANY module. Without `-am` those modules are not in the reactor, so they resolve from the local repository as artifacts that were built earlier, the patch has no effect on what runs, and the task becomes unsolvable. Use `mvn test -pl <module> -am -Dtest=... -Dsurefire.failIfNoSpecifiedTests=false`, never `mvn test -pl <module> -Dtest=...`.")
        item("**When you combine `-am` with `-Dtest=`, you MUST also pass `-Dsurefire.failIfNoSpecifiedTests=false`** (on surefire older than 2.12, `-DfailIfNoTests=false`). `-am` runs the tests of every upstream module too, and without the flag the build fails with `No tests were executed!` in the first upstream module that has no test matching the filter, before your module is reached.")
        item("For Gradle this is already handled: `./gradlew :module:test` rebuilds the modules it depends on.")
        item("**Every test command MUST run from the repository root.** In the benchmark it is executed there, on its own. If the command only works inside a subdirectory — a nested project with its own build file, for example — put the change of directory INTO the command itself: return `cd <subdir> && mvn test -pl <module> -am -Dtest=... -Dsurefire.failIfNoSpecifiedTests=false`, not the bare `mvn` command. Running the tool with a different working directory does not count; whatever you return has to work from the root.")
        item("Never prefix individual test or build commands with `export VAR=...` to work around a missing global default — fix the default instead.")
        item("IMPORTANT: Make sure that you have run the EXACT test command before returning it to verify that it actually works.")
        item("DO NOT return commands like `./gradlew :core:test --tests \"*AppTest*\"` when you actually ran `source ~/.sdkman/bin/sdkman-init.sh && ./gradlew :core:test --tests \"*AppTest*\"` or `./gradlew :core:test --tests \"*AppTest*\" --quiet`. THE TEST COMMAND MUST BE LITERALLY IDENTICAL TO WHAT YOU EXECUTED.")
        item("In setupCommands, group commands by module. Use empty string \"\" for root-level or cross-module commands. Use the module name (e.g., \"core\") for module-specific commands. Include the test execution command for each module under its module key.")
        item("If tests are not compilable or failing due to dependency errors (e.g., NoSuchMethodError, unresolved references), stop and call the finish tool with your best effort command.")
        item("NEVER run all tests at once. Only run the specific test suites listed above. So runnign test tasks without providing full test suite names is not allowed.")
    }

    h1("Example of test results in finish tool")
    +"For `src/test/java/com/example/myapp/FooTest.java` in a maven project:"
    +"Return testSuiteName=`com.example.myapp.FooTest` and testCommand=`mvn test -Dtest=com.example.myapp.FooTest`"
    +"setupCommands: `{\"\": [\"mvn test -Dtest=com.example.myapp.FooTest\"]}`"
    br()
    +"If there is a module name (e.g., module `gson`): testSuiteName=`gson:com.google.gson.functional.FailTest`"
    +"setupCommands: `{\"gson\": [\"mvn test -Dtest=com.google.gson.functional.FailTest\"]}`"
}

internal fun generateCompileTestPrompt(
    agentExplanation: String?,
    testSuitePaths: List<String>,
): String = markdown {
    +"There is a project checked out for you in a docker container."
    +"To execute commands in this docker, you can use the ${DockerCommandExecutor.NAME} tool."
    +"You can use the ${ThinkTool.NAME} tool to think about the commands."
    br()
    agentExplanation?.let { explanation ->
        h3("Container-specific explanation:")
        +explanation
    }

    h1("Your task:")
    +"Compile the following test files WITHOUT running them and WITHOUT compiling the entire project:"
    bulleted {
        for (path in testSuitePaths) {
            item(path)
        }
    }
    +"Return the commands that you used to compile the test files."
    +"The task is complete as soon as all test files compile successfully (exit code 0) without running any tests."

    h2("How to compile test files")
    +"Choose the appropriate compilation command based on the build system:"
    bulleted {
        item("**Gradle**: Use `./gradlew :module:testClasses` targeting only the relevant module. This compiles all test sources and their main source dependencies without running any tests. Do NOT use the `test` or `build` tasks.")
        item("**Maven**: Use `mvn test-compile -pl <module> -am` to compile only the test sources of the relevant module without running tests. `-pl <module>` targets the specific module, `-am` also builds upstream modules it depends on.")
        item("**Other build systems**: Find the equivalent compile-only command that targets just the test file's module.")
    }

    h2("IMPORTANT NOTES")
    bulleted {
        item("DO NOT run any tests. The goal is compilation only.")
        item("DO NOT compile the entire project. Target only the modules that contain the specified test files.")
        item("Compiling a test file implies compiling all source classes and dependencies it transitively relies on — but nothing beyond that.")
        item("First, identify which module each test file belongs to. Group test files by module — if multiple test files belong to the same module, a single compilation command for that module is sufficient to compile all of them. Run one compile command per unique module.")
        item("Make sure you have compiled ALL modules that contain at least one of the listed test files. Do not stop after the first successful module compilation.")
        item("Set default environment versions so that the compile commands can be run without prefixing other commands.")
        item("For all languages and tools that require switching versions (e.g., via sdkman or uv), set the corresponding default version (e.g., `sdk default java <version>`) and verify it.")
        item("Do not change the code of the project.")
        item("Compile commands must be as simple and targeted as possible. Avoid extra flags unless strictly necessary.")
        item("IMPORTANT: Make sure you have run the EXACT compile commands before returning them to verify they actually work.")
        item("DO NOT return commands like `./gradlew :core:testClasses` when you actually ran `source ~/.sdkman/bin/sdkman-init.sh && ./gradlew :core:testClasses`. THE COMPILE COMMAND MUST BE LITERALLY IDENTICAL TO WHAT YOU EXECUTED.")
        item("If a test is not compilable due to dependency errors (e.g., unresolved references, NoSuchMethodError), stop and call the finish tool with your best effort command")
        item("As soon as all modules have been compiled successfully (exit code 0), IMMEDIATELY call the finish tool. Do NOT do any further actions, reasoning, or verification steps after all compilations succeed.")
    }

    h1("Example of compile results in finish tool")
    +"For test files spread across two Maven modules `core` and `util`:"
    +"compileCommands=`[\"mvn test-compile -pl core -am\", \"mvn test-compile -pl util -am\"]`"
    br()
    +"For test files all within a single Gradle module `core`:"
    +"compileCommands=`[\"./gradlew :core:testClasses\"]`"
    br()
    +"For test files spread across two Gradle modules `core` and `util`:"
    +"compileCommands=`[\"./gradlew :core:testClasses\", \"./gradlew :util:testClasses\"]`"
}