plugins {
    id("benchmark.kotlin-conventions")
    `java-library`
}

dependencies {
    api(project(":common"))

    // --- api: types exposed in :core's public signatures / consumed transitively downstream ---
    api(libs.koog.agents)
    api(libs.koog.prompt.llm)
    api(libs.docker.java)
    api(libs.docker.java.transport.httpclient5)

    // --- implementation ---
    implementation(libs.koog.prompt.executor.openai.client)
    implementation(libs.kotlinx.datetime)
    implementation(libs.ktor.client.cio)
    implementation(libs.logback.classic)
    implementation(libs.jgit)
    implementation(libs.jansi)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit.jupiter.params)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.koog.agents.test)
}

tasks {
    // Local secrets are read from the source tree at runtime and must never end up in build outputs.
    processResources { exclude("config/env.secret.properties") }

    // Default test task excludes docker & github tests
    register<JavaExec>("dockerCleanup") {
        group = "verification"
        description = "Clean Docker containers before tests"
        classpath = sourceSets["main"].runtimeClasspath
        mainClass.set("org.jetbrains.research.benchmark.assistant.docker.DockerCleanupKt")
    }

    register<JavaExec>("runSpecificationJudges") {
        group = "application"
        description = "Run specification judges on a dataset"
        classpath = sourceSets["main"].runtimeClasspath
        mainClass.set("org.jetbrains.research.benchmark.assistant.quality.RunSpecificationJudgesKt")
    }

    register<JavaExec>("sweToHarborConverter") {
        group = "application"
        description = "Convert SWE tasks to Harbor format"
        classpath = sourceSets["main"].runtimeClasspath
        mainClass.set("org.jetbrains.research.benchmark.assistant.tasks.harbor.SweToHarborConverterKt")
        standardInput = System.`in`
    }

    // test/testLocal/testAll come from benchmark.kotlin-conventions; clean docker first.
    named<Test>("testLocal") { dependsOn("dockerCleanup") }
    named<Test>("testAll") { dependsOn("dockerCleanup") }
}
