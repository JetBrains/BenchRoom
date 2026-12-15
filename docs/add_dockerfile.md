# Adding a dockerfile for project setup

Create a dockerfile with the language that you need installed. Usually it is nice to install something that can deal
with multiple language versions, such as SDKMAN for java/kotlin or Anaconda for python.

Make sure you set the working directory of the agent with the following line:
```
WORKDIR /root/agent-work
```
For an example, take a look [here](../docker/jvm/Dockerfile)

If you have created a dockerfile, please update the docker config. More info [here](collection-pipeline-config.md).
In case you want to provide some instructions for the agent on how to use your image, add them under the 
`agent_explanation`.

In addition, to improve the reliability of the agent, you can add a [`TestOutputClassifier`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/util/testoutput/TestOutputClassifier.kt) for the new language/build 
system. The agent will use an AI fallback otherwise, but this can be flaky. Check out [`MavenTestOutputClassifier.kt`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/util/testoutput/MavenTestOutputClassifier.kt)
to see an example of this. To make sure that this classifier is actually used, add it to 
`testOutputClassifierRegistry` in [`HeuristicTestOutputClassifier`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/util/testoutput/HeuristicTestOutputClassifier.kt),
and fill in its `buildProgressPatterns`: how this build system says that a test filter matched nothing, that tests
ran, that compiling failed, and that dependency resolution failed. The image bake runs each test command once at the
base commit, and these patterns decide whether the build got far enough to warm the caches; output that matches none
of them fails the bake (see `buildProgress` in [`TestOutputClassifier.kt`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/util/testoutput/TestOutputClassifier.kt)).

The image bake also needs a handler for the new build tool: how to recognise a project that uses it, which test
reports and processes it leaves behind, where it keeps credentials, and what keeps its build working offline. See
[adding_image_bake_prep_steps.md](adding_image_bake_prep_steps.md).