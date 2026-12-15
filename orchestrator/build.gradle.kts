plugins {
    id("benchmark.kotlin-conventions")
    application
}

dependencies {
    // Depend on root project (shared models, VCS clients, etc.), model, and collection-pipeline
    implementation(project(":common"))

    // Ktor server
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.client.logging)

    // Ktor client (for TeamCity API calls)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.content.negotiation)

    implementation(libs.koog.prompt.executor.openai.client)

    // Exposed (SQL framework) + PostgreSQL
    implementation(libs.bundles.exposed)
    implementation(libs.postgresql)

    // Schema migrations (PostgreSQL only; SQLite tables come from Exposed)
    implementation(libs.flyway.core)
    implementation(libs.flyway.database.postgresql)

    // Logging
    implementation(libs.logback.classic)

    implementation(libs.sqlite.jdbc)

    // Testing
    testImplementation(kotlin("test"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.testcontainers.postgresql)
}

// BuiltInPresetsTest reads pipeline defaults outside this module, so changes to those files must invalidate the test task.
tasks.withType<Test>().configureEach {
    inputs.dir(rootProject.file("collection-pipeline/src/main/resources/config")).withPathSensitivity(PathSensitivity.RELATIVE)
}

// Pin ktor/netty to a single version to avoid a transitive classpath conflict.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "io.ktor") useVersion("3.3.0")
        if (requested.group == "io.netty") useVersion("4.2.4.Final")
    }
}

// Sized for a container memory limit of about 1 GiB. The JVM default would cap the
// heap at 25% (~256Mi); 55% plus a capped Netty direct-buffer pool leaves room for metaspace,
// code cache and thread stacks while still fitting under the limit, so the kernel never OOM-kills
// the container before the JVM can report (and dump) the failure itself.
private fun memoryJvmArgs(heapDumpPath: String) = listOf(
    "-XX:MaxRAMPercentage=55.0",
    "-XX:MaxDirectMemorySize=96m",
    "-XX:+HeapDumpOnOutOfMemoryError",
    "-XX:HeapDumpPath=$heapDumpPath",
    "-XX:+ExitOnOutOfMemoryError",
)

application {
    mainClass.set("org.jetbrains.research.benchmark.assistant.orchestrator.MainKt")
    applicationDefaultJvmArgs = memoryJvmArgs("/dumps")
}

// /dumps only exists in the runtime image, so a local `run` writes next to the logs instead.
tasks.named<JavaExec>("run") {
    jvmArgs = memoryJvmArgs(rootProject.file("logs").absolutePath)
}
