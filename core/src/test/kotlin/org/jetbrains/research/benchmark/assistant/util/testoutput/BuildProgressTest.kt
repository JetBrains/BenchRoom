package org.jetbrains.research.benchmark.assistant.util.testoutput

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How far a failed build got, on realistic Gradle, Maven and Pytest outputs of a warm-up command at the base commit. */
class BuildProgressTest {

    private val classifier = HeuristicTestOutputClassifier()

    @Test
    fun `gradle filter matches nothing`() {
        val output =
            "> Task :core:compileTestKotlin\n" +
            "> Task :core:test FAILED\n" +
            "\n" +
            "FAILURE: Build failed with an exception.\n" +
            "\n" +
            "* What went wrong:\n" +
            "Execution failed for task ':core:test'.\n" +
            "> No tests found for given includes: [CalculatorTest](--tests filter)\n" +
            "\n" +
            "BUILD FAILED in 41s"

        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `gradle tests failed`() {
        val output =
            "> Task :core:test\n" +
            "\n" +
            "CalculatorTest > sum() FAILED\n" +
            "\n" +
            "16 tests completed, 3 failed\n" +
            "\n" +
            "> Task :core:test FAILED\n" +
            "\n" +
            "BUILD FAILED in 1m 3s"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `gradle compile failed`() {
        val output =
            "> Task :youtrack-agents:compileTestKotlin FAILED\n" +
            "e: Unresolved reference 'executeStreaming'.\n" +
            "\n" +
            "FAILURE: Build failed with an exception.\n" +
            "\n" +
            "* What went wrong:\n" +
            "Execution failed for task ':youtrack-agents:compileTestKotlin'.\n" +
            "> Compilation error. See log for more details\n" +
            "\n" +
            "BUILD FAILED in 2m 10s"

        assertEquals(BuildProgress.COMPILE_FAILED, classifier.buildProgress(output))
    }

    // Not a parity case: the script classifies this as a compile failure. Real output of Gradle 8.10.2 for a
    // dependency that doesn't exist.
    @Test
    fun `gradle that cannot resolve a dependency of a compile task fails the bake`() {
        val output =
            "FAILURE: Build failed with an exception.\n" +
            "\n" +
            "* What went wrong:\n" +
            "Execution failed for task ':compileJava'.\n" +
            "> Could not resolve all files for configuration ':compileClasspath'.\n" +
            "   > Could not find com.example:does-not-exist:1.0.\n" +
            "     Searched in the following locations:\n" +
            "       - https://repo.maven.apache.org/maven2/com/example/does-not-exist/1.0/does-not-exist-1.0.pom\n" +
            "     Required by:\n" +
            "         root project :\n" +
            "\n" +
            "BUILD FAILED in 2s"

        assertEquals(BuildProgress.RESOLUTION_FAILED, classifier.buildProgress(output))
    }

    // Real output of Gradle 8.10.2 with the Kotlin plugin 2.0.21.
    @Test
    fun `gradle that cannot resolve a dependency of a Kotlin compile task fails the bake`() {
        val output =
            "* What went wrong:\n" +
            "Execution failed for task ':compileKotlin'.\n" +
            "> Could not resolve all files for configuration ':compileClasspath'.\n" +
            "   > Could not find com.example:does-not-exist:1.0.\n" +
            "\n" +
            "BUILD FAILED in 23s"

        assertEquals(BuildProgress.RESOLUTION_FAILED, classifier.buildProgress(output))
    }

    // As some versions of the Kotlin plugin report it, nested under a cause of their own.
    @Test
    fun `gradle that cannot resolve a dependency under a nested cause fails the bake`() {
        val output =
            "* What went wrong:\n" +
            "Execution failed for task ':compileKotlin'.\n" +
            "> Error while evaluating property 'filteredArgumentsMap' of task ':compileKotlin'.\n" +
            "   > Could not resolve all files for configuration ':compileClasspath'.\n" +
            "      > Could not find com.example:does-not-exist:1.0.\n" +
            "\n" +
            "BUILD FAILED in 23s"

        assertEquals(BuildProgress.RESOLUTION_FAILED, classifier.buildProgress(output))
    }

    @Test
    fun `gradle that cannot resolve a dependency fails the bake with CRLF line ends too`() {
        val output =
            "* What went wrong:\r\n" +
            "Execution failed for task ':compileKotlin'.\r\n" +
            "> Error while evaluating property 'filteredArgumentsMap' of task ':compileKotlin'.\r\n" +
            "   > Could not resolve all files for configuration ':compileClasspath'.\r\n" +
            "      > Could not find com.example:does-not-exist:1.0.\r\n" +
            "\r\n" +
            "BUILD FAILED in 23s"

        assertEquals(BuildProgress.RESOLUTION_FAILED, classifier.buildProgress(output))
    }

    @Test
    fun `gradle configuration died`() {
        val output =
            "FAILURE: Build failed with an exception.\n" +
            "\n" +
            "* Where:\n" +
            "Settings file '/repo/settings.gradle.kts' line: 12\n" +
            "\n" +
            "* What went wrong:\n" +
            "Specify credentials for the Maven repository\n" +
            "\n" +
            "BUILD FAILED in 3s"

        assertNull(classifier.buildProgress(output))
    }

    @Test
    fun `maven tests failed`() {
        val output =
            "[INFO] -------------------------------------------------------\n" +
            "[INFO]  T E S T S\n" +
            "[INFO] -------------------------------------------------------\n" +
            "[ERROR] Tests run: 12, Failures: 3, Errors: 0, Skipped: 0\n" +
            "[INFO] \n" +
            "[INFO] Results:\n" +
            "[INFO] BUILD FAILURE"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `maven filter matches nothing`() {
        val output =
            "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:3.2.5:test (default-test) on project calculator: No tests matching pattern \"ProductTest\" were executed! (Set -Dsurefire.failIfNoSpecifiedTests=false to ignore this error.)\n" +
            "[INFO] BUILD FAILURE"

        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `maven compile error`() {
        val output =
            "[ERROR] COMPILATION ERROR : \n" +
            "[ERROR] /root/calculator/src/test/java/CalculatorTest.java:[5,16] cannot find symbol\n" +
            "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.11.0:testCompile (default-testCompile) on project calculator: Compilation failure\n" +
            "[INFO] BUILD FAILURE"

        assertEquals(BuildProgress.COMPILE_FAILED, classifier.buildProgress(output))
    }

    @Test
    fun `maven resolution failed`() {
        val output =
            "[ERROR] Failed to execute goal on project calculator: Could not resolve dependencies for project org.example:calculator:jar:1.0: The following artifacts could not be resolved: org.example:missing:jar:2.0\n" +
            "[INFO] BUILD FAILURE"

        assertEquals(BuildProgress.RESOLUTION_FAILED, classifier.buildProgress(output))
    }

    // Not a parity case: the script classifies this as a compile failure. Real output of Maven 3.9 for a compiler
    // plugin dependency that doesn't exist.
    @Test
    fun `maven whose compiler plugin cannot resolve its own dependencies fails the bake`() {
        val output =
            "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.11.0:compile (default-compile) on project demo: " +
                "Execution default-compile of goal org.apache.maven.plugins:maven-compiler-plugin:3.11.0:compile failed: " +
                "Plugin org.apache.maven.plugins:maven-compiler-plugin:3.11.0 or one of its dependencies could not be resolved:\n" +
            "[ERROR] \tCould not find artifact org.codehaus.plexus:plexus-compiler-javac:jar:99.0.0 in central (https://repo.maven.apache.org/maven2)\n" +
            "[ERROR] -> [Help 1]"

        assertEquals(BuildProgress.RESOLUTION_FAILED, classifier.buildProgress(output))
    }

    @Test
    fun `maven plugin resolution failure fails the bake when its line names the plugin again`() {
        val output =
            "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.11.0:compile (default-compile) on project demo: " +
                "Plugin org.apache.maven.plugins:maven-compiler-plugin:3.11.0 or one of its dependencies could not be resolved: " +
                "Failed to collect dependencies at org.apache.maven.plugins:maven-compiler-plugin:jar:3.11.0\n" +
            "[ERROR] -> [Help 1]"

        assertEquals(BuildProgress.RESOLUTION_FAILED, classifier.buildProgress(output))
    }

    @Test
    fun `maven tests ran beats a resolution error`() {
        val output =
            "[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0\n" +
            "[ERROR] Failed to execute goal on project app: Could not resolve dependencies for project org.example:app:jar:1.0\n" +
            "[INFO] BUILD FAILURE"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `no tests beats tests ran`() {
        val output =
            "[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0\n" +
            "[ERROR] No tests were executed!\n" +
            "[INFO] BUILD FAILURE"

        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `maven quiet mode with failing tests`() {
        val output =
            "[ERROR] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.1 s <<< FAILURE! -- in CalculatorTest\n" +
            "[ERROR] Failures: \n" +
            "[ERROR]   CalculatorTest.sum:12 expected: <3> but was: <4>"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `lower case still matches`() {
        val output =
            "no tests found for given includes: [x]"

        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `no output at all`() {
        val output =
            "bash: mvn: command not found"

        assertNull(classifier.buildProgress(output))
    }


    // The Pytest outputs are excerpts, kept verbatim, of
    // what pytest 9.1.1 printed for a small project with a failing test, a broken fixture, a broken import and a
    // test class that cannot be collected.

    @Test
    fun `pytest with failing tests keeps the image`() {
        val output = "FAILED tests/test_calc.py::test_sum - assert 3 == 4\n" +
            "========================= 1 failed, 1 passed in 0.01s =========================="

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `quiet pytest with failing tests keeps the image`() {
        // `-q -rN`: the summary line is the only sign that tests ran.
        val output = "tests/test_calc.py:4: AssertionError\n" +
            "1 failed, 1 passed in 0.01s"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `very quiet pytest, which prints no summary line, keeps the image when a test failed`() {
        val output = "=========================== short test summary info ============================\n" +
            "FAILED tests/test_calc.py::test_sum - assert 3 == 4"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `very quiet pytest keeps the image when a fixture failed`() {
        val output = "==================================== ERRORS ====================================\n" +
            "__________________________ ERROR at setup of test_db ___________________________\n" +
            "E       RuntimeError: no db\n" +
            "=========================== short test summary info ============================\n" +
            "ERROR tests/test_fixture.py::test_db - RuntimeError: no db"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `very quiet pytest keeps the image when a fixture failed after the test`() {
        val output = "==================================== ERRORS ====================================\n" +
            "_________________________ ERROR at teardown of test_ok _________________________\n" +
            "E       RuntimeError: cleanup failed\n" +
            "=========================== short test summary info ============================\n" +
            "ERROR tests/test_teardown.py::test_ok - RuntimeError: cleanup failed"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `pytest that could not collect a test class fails the bake`() {
        val output = "collected 0 items / 1 error\n\n" +
            "==================================== ERRORS ====================================\n" +
            "_____________________ ERROR collecting tests/test_class.py _____________________\n" +
            "=========================== short test summary info ============================\n" +
            "ERROR tests/test_class.py::TestCalc - Failed: In tests/test_class.py::TestCal...\n" +
            "!!!!!!!!!!!!!!!!!!!! Interrupted: 1 error during collection !!!!!!!!!!!!!!!!!!!!\n" +
            "=============================== 1 error in 0.04s ==============================="

        assertNull(classifier.buildProgress(output))
    }

    @Test
    fun `very quiet pytest that could not collect a test class fails the bake`() {
        val output = "==================================== ERRORS ====================================\n" +
            "_____________________ ERROR collecting tests/test_class.py _____________________\n" +
            "=========================== short test summary info ============================\n" +
            "ERROR tests/test_class.py::TestCalc - Failed: In tests/test_class.py::TestCal...\n" +
            "!!!!!!!!!!!!!!!!!!!! Interrupted: 1 error during collection !!!!!!!!!!!!!!!!!!!!"

        assertNull(classifier.buildProgress(output))
    }

    @Test
    fun `pytest that deselected every test keeps the image`() {
        val output = "============================ 2 deselected in 0.00s ============================="

        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `quiet pytest that deselected every test keeps the image`() {
        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress("2 deselected in 0.00s"))
    }

    @Test
    fun `pytest that ran some tests and deselected others counts as tests ran`() {
        val output = "FAILED tests/test_calc.py::test_sum - assert 3 == 4\n" +
            "1 failed, 1 deselected in 0.01s"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `pytest whose test path does not exist keeps the image`() {
        val output = "ERROR: file or directory not found: tests/test_new.py\n\n" +
            "============================ no tests ran in 0.00s ============================="

        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `pytest that could not import a test module fails the bake`() {
        val output = "ERROR tests/test_broken.py\n" +
            "!!!!!!!!!!!!!!!!!!!! Interrupted: 1 error during collection !!!!!!!!!!!!!!!!!!!!\n" +
            "=============================== 1 error in 0.04s ==============================="

        assertNull(classifier.buildProgress(output))
    }

    // Real output of pytest 9.1.1 for `pytest -k test_new` when another test module can't be imported.
    @Test
    fun `pytest that deselected every test but could not import a test module fails the bake`() {
        val output = "collected 2 items / 1 error / 2 deselected / 0 selected\n" +
            "ERROR tests/test_broken.py\n" +
            "!!!!!!!!!!!!!!!!!!!! Interrupted: 1 error during collection !!!!!!!!!!!!!!!!!!!!\n" +
            "======================== 2 deselected, 1 error in 0.04s ========================"

        assertNull(classifier.buildProgress(output))
    }

    @Test
    fun `quiet pytest that deselected every test but could not import a test module fails the bake`() {
        val output = "ERROR tests/test_broken.py\n" +
            "!!!!!!!!!!!!!!!!!!!! Interrupted: 1 error during collection !!!!!!!!!!!!!!!!!!!!\n" +
            "2 deselected, 1 error in 0.03s"

        assertNull(classifier.buildProgress(output))
    }

    @Test
    fun `quiet pytest that could not import a test module fails the bake`() {
        val output = "!!!!!!!!!!!!!!!!!!!! Interrupted: 1 error during collection !!!!!!!!!!!!!!!!!!!!\n" +
            "1 error in 0.04s"

        assertNull(classifier.buildProgress(output))
    }

    @Test
    fun `coloured output is classified like plain output`() {
        val output = "[\u001B[1;34mINFO\u001B[m] \u001B[1mResults:\u001B[m\n" +
            "[\u001B[1;31mERROR\u001B[m] Failures: 1"

        assertEquals(BuildProgress.TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `the earliest progress found wins, whichever build system finds it`() {
        // Maven comes before Gradle in the registry and finds a compile failure; Gradle finds that no test matched.
        val output = "[ERROR] COMPILATION ERROR\n" +
            "> No tests found for given includes: [CalculatorTest](--tests filter)"

        assertEquals(BuildProgress.NO_TESTS_RAN, classifier.buildProgress(output))
    }

    @Test
    fun `each build system answers from its own patterns only`() {
        val gradleCompileFailure = "Execution failed for task ':core:compileKotlin'.\n> Compilation error. See log for more details"
        val mavenTestsRan = "[INFO] Results:\n[ERROR] Failures: 1"

        assertEquals(BuildProgress.COMPILE_FAILED, GradleTestOutputClassifier().buildProgress(gradleCompileFailure))
        assertNull(GradleTestOutputClassifier().buildProgress(mavenTestsRan))
        assertEquals(BuildProgress.TESTS_RAN, MavenTestOutputClassifier().buildProgress(mavenTestsRan))
        assertNull(MavenTestOutputClassifier().buildProgress(gradleCompileFailure))
        assertEquals(BuildProgress.NO_TESTS_RAN, PytestTestOutputClassifier().buildProgress("2 deselected in 0.00s"))
        assertNull(TestsCmdTestOutputClassifier().buildProgress(mavenTestsRan), "tests.cmd has no patterns yet")
    }
}
