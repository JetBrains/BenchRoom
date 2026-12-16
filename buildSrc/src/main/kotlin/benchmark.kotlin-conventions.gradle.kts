plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

group = property("group") as String
version = property("version") as String

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        freeCompilerArgs.add("-opt-in=kotlin.time.ExperimentalTime")
    }
}

tasks {
    // Enable debug logging for all tests. The logback config lives in :core's main resources.
    withType<Test>().configureEach {
        val logbackFile = rootProject.file("core/src/main/resources/debug/logback.xml")
        systemProperty("logback.configurationFile", logbackFile.absolutePath)
    }


    // Standard test-task contract shared by every module:
    //   test      - fast subset: excludes @docker and @external
    //   testLocal - includes docker tests, excludes @external
    //   testAll   - everything
    // Modules with docker tests add `dependsOn("dockerCleanup")` to testLocal/testAll themselves.
    // `outputs.upToDateWhen { false }` forces a re-run; only needed for the flaky docker/external
    // tests, so plain unit tests (`test`) keep normal up-to-date caching.
    named<Test>("test") {
        useJUnitPlatform {
            excludeTags("docker", "external")
        }
    }

    register<Test>("testLocal") {
        outputs.upToDateWhen { false }
        useJUnitPlatform {
            excludeTags("external")
        }
    }

    register<Test>("testAll") {
        outputs.upToDateWhen { false }
        useJUnitPlatform()
    }
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(platform(libs.findLibrary("netty-bom").get()))
    implementation(platform(libs.findLibrary("jackson-bom").get()))

    constraints {
        implementation(libs.findLibrary("httpcore5").get())
        implementation(libs.findLibrary("httpcore5-h2").get())
        implementation(libs.findLibrary("commons-io").get())
        implementation(libs.findLibrary("guava").get())
    }
}
