plugins {
    id("benchmark.kotlin-conventions")
    application
}

dependencies {
    implementation(project(":common"))
    implementation(project(":core"))

    implementation(libs.bundles.ktor.client)

    implementation(libs.koog.agents)
    implementation(libs.koog.prompt.llm)
    implementation(libs.logback.classic)
    implementation(libs.docker.java)
    implementation(libs.clikt)

    // Testing
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.junit.jupiter)
}

application {
    mainClass.set(
        "org.jetbrains.research.benchmark.assistant.FullPipelineKt"
    )
    // Without an explicit ceiling the JVM caps the heap at 25% of available RAM, which large
    // collection runs exhaust. The dump is the only artifact that makes the next OOM diagnosable,
    // and exiting on it stops a half-collected run from reporting partial results as success.
    // `logs` is relative to the working directory set below, matching the logback output dir.
    applicationDefaultJvmArgs = listOf(
        "-XX:MaxRAMPercentage=75.0",
        "-XX:+HeapDumpOnOutOfMemoryError",
        "-XX:HeapDumpPath=logs",
        "-XX:+ExitOnOutOfMemoryError",
    )
}

tasks {
    withType<JavaExec>().configureEach {
        workingDir = rootProject.projectDir
    }

    // test/testLocal/testAll come from benchmark.kotlin-conventions; clean docker first
    // via :core's single dockerCleanup task (DockerCleanupKt lives in :core).
    named<Test>("testLocal") { dependsOn(":core:dockerCleanup") }
    named<Test>("testAll") { dependsOn(":core:dockerCleanup") }

    named<JavaExec>("run") {
        // env variable overrides whatever is in ./gradlew --args
        val runArgs = System.getenv("RUN_ARGS")
        if (runArgs.isNullOrEmpty().not()) {
            val argsList = runArgs.trim().split(" ").filter { it.isNotBlank() }
            args(argsList)
        }
    }


    register<JavaExec>("qualityCheck") {
        group = "verification"
        description = "Run quality check on dataset"
        classpath = sourceSets["main"].runtimeClasspath
        mainClass.set("org.jetbrains.research.benchmark.assistant.quality.QualityCheckKt")
        val runArgs = System.getenv("RUN_ARGS")
        if (runArgs.isNullOrEmpty().not()) {
            val argsList = runArgs.trim().split(" ").filter { it.isNotBlank() }
            args(argsList)
        }
    }
}
