package org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PatchClassifierTest {

    @Test
    fun `test isTestHeuristic detects Python test files with test_ prefix`() {
        assertTrue(isTestHeuristic("tests/template_tests/test_context.py"))
        assertTrue(isTestHeuristic("test_example.py"))
        assertTrue(isTestHeuristic("some/path/test_utils.py"))
        assertTrue(isTestHeuristic("Tests/Test_Something.Py")) // case insensitive
    }

    @Test
    fun `test isTestHeuristic detects Python test files with _test suffix`() {
        assertTrue(isTestHeuristic("example_test.py"))
        assertTrue(isTestHeuristic("some/path/utils_test.py"))
        assertTrue(isTestHeuristic("Context_Test.Py")) // case insensitive
    }

    @Test
    fun `test isTestHeuristic detects test directories`() {
        assertTrue(isTestHeuristic("src/test/Example.java"))
        assertTrue(isTestHeuristic("src/tests/Example.py"))
        assertTrue(isTestHeuristic("src/Test/Example.java")) // case insensitive
        assertTrue(isTestHeuristic("__tests__/Example.js"))
        assertTrue(isTestHeuristic("src/__tests__/Example.ts"))
        assertTrue(isTestHeuristic("__test__/Example.js"))
        assertTrue(isTestHeuristic("src/__test__/Example.ts"))
        assertTrue(isTestHeuristic("src/spec/Example.rb"))
        assertTrue(isTestHeuristic("src/specs/Example.js"))
        assertTrue(isTestHeuristic("__spec__/Example.js"))
        assertTrue(isTestHeuristic("__specs__/Example.js"))
        assertTrue(isTestHeuristic("src/testing/Example.java"))
    }

    @Test
    fun `test isTestHeuristic detects test file patterns`() {
        assertTrue(isTestHeuristic("ExampleTest.java"))
        assertTrue(isTestHeuristic("ExampleTests.kt"))
        assertTrue(isTestHeuristic("some/path/ExampleTest.py"))
        assertTrue(isTestHeuristic("ExampleSpec.js"))
        assertTrue(isTestHeuristic("ExampleSpecs.ts"))
        assertTrue(isTestHeuristic("ExampleTestCase.java"))
        assertTrue(isTestHeuristic("ExampleTestCases.kt"))
    }

    @Test
    fun `test isTestHeuristic detects test resources`() {
        assertTrue(isTestHeuristic("src/test/resources/config.json"))
        assertTrue(isTestHeuristic("src/test/resources/data.yml"))
        assertTrue(isTestHeuristic("src/test/resources/data.yaml"))
        assertTrue(isTestHeuristic("src/test/resources/schema.xml"))
        assertTrue(isTestHeuristic("src/test/resources/data.csv"))
        assertTrue(isTestHeuristic("src/test/resources/output.txt"))
        assertTrue(isTestHeuristic("__fixtures__/data.json"))
        assertTrue(isTestHeuristic("src/__fixtures__/mock.js"))
    }

    @Test
    fun `test isTestHeuristic rejects non-test files`() {
        assertFalse(isTestHeuristic("src/main/Example.java"))
        assertFalse(isTestHeuristic("src/Example.kt"))
        assertFalse(isTestHeuristic("utils.py"))
        assertFalse(isTestHeuristic("context.py"))
        assertFalse(isTestHeuristic("src/main/resources/config.json"))
        assertFalse(isTestHeuristic("README.md"))
        assertFalse(isTestHeuristic("build.gradle"))
    }

    @Test
    fun `test isTestHeuristic handles Windows path separators`() {
        assertTrue(isTestHeuristic("src\\test\\Example.java"))
        assertTrue(isTestHeuristic("tests\\test_example.py"))
        assertTrue(isTestHeuristic("Tests\\Template_Tests\\Test_Context.Py"))
    }

    @Test
    fun `test isTestHeuristic handles mixed case`() {
        assertTrue(isTestHeuristic("Src/Test/Example.Java"))
        assertTrue(isTestHeuristic("TESTS/example.py"))
        assertTrue(isTestHeuristic("Test_Example.PY"))
        assertTrue(isTestHeuristic("Example_Test.PY"))
    }

    @Test
    fun `test isTestHeuristic edge cases`() {
        // Files that contain 'test' but are not actually test files
        assertFalse(isTestHeuristic("testament.py"))
        assertFalse(isTestHeuristic("latest.py"))
        assertFalse(isTestHeuristic("contest.py"))

        // Valid test files
        assertTrue(isTestHeuristic("test_.py")) // minimal test_ prefix
        assertTrue(isTestHeuristic("_test.py")) // minimal _test suffix
    }

    @Test
    fun `test isTestHeuristic detects Java test files with Test suffix`() {
        assertTrue(isTestHeuristic("UserServiceTest.java"))
        assertTrue(isTestHeuristic("AccountControllerTest.java"))
        assertTrue(isTestHeuristic("UtilsTest.java"))
        assertTrue(isTestHeuristic("src/test/java/com/example/UserServiceTest.java"))
        assertTrue(isTestHeuristic("app/src/test/java/UserTest.java"))
    }

    @Test
    fun `test isTestHeuristic detects Java test files with Tests suffix`() {
        assertTrue(isTestHeuristic("UserServiceTests.java"))
        assertTrue(isTestHeuristic("IntegrationTests.java"))
        assertTrue(isTestHeuristic("src/test/java/com/example/UserServiceTests.java"))
    }

    @Test
    fun `test isTestHeuristic detects Java TestCase files`() {
        assertTrue(isTestHeuristic("UserServiceTestCase.java"))
        assertTrue(isTestHeuristic("AccountTestCases.java"))
        assertTrue(isTestHeuristic("src/test/java/com/example/UserTestCase.java"))
    }

    @Test
    fun `test isTestHeuristic detects Kotlin test files with Test suffix`() {
        assertTrue(isTestHeuristic("UserServiceTest.kt"))
        assertTrue(isTestHeuristic("AccountControllerTest.kt"))
        assertTrue(isTestHeuristic("UtilsTest.kt"))
        assertTrue(isTestHeuristic("src/test/kotlin/com/example/UserServiceTest.kt"))
        assertTrue(isTestHeuristic("app/src/test/kotlin/UserTest.kt"))
        assertTrue(isTestHeuristic("UserServiceTest.kts"))
        assertTrue(isTestHeuristic("src/test/kotlin/com/example/UserServiceTest.kts"))
    }

    @Test
    fun `test isTestHeuristic detects Kotlin test files with Tests suffix`() {
        assertTrue(isTestHeuristic("UserServiceTests.kt"))
        assertTrue(isTestHeuristic("IntegrationTests.kt"))
        assertTrue(isTestHeuristic("src/test/kotlin/com/example/UserServiceTests.kt"))
        assertTrue(isTestHeuristic("IntegrationTests.kts"))
    }

    @Test
    fun `test isTestHeuristic detects Kotlin TestCase files`() {
        assertTrue(isTestHeuristic("UserServiceTestCase.kt"))
        assertTrue(isTestHeuristic("AccountTestCases.kt"))
        assertTrue(isTestHeuristic("src/test/kotlin/com/example/UserTestCase.kt"))
        assertTrue(isTestHeuristic("UserServiceTestCase.kts"))
    }

    @Test
    fun `test isTestHeuristic detects Kotlin Spec files`() {
        assertTrue(isTestHeuristic("UserServiceSpec.kt"))
        assertTrue(isTestHeuristic("AccountSpec.kt"))
        assertTrue(isTestHeuristic("IntegrationSpecs.kt"))
        assertTrue(isTestHeuristic("src/test/kotlin/com/example/UserSpec.kt"))
        assertTrue(isTestHeuristic("UserServiceSpec.kts"))
        assertTrue(isTestHeuristic("IntegrationSpecs.kts"))
    }

    @Test
    fun `test isTestHeuristic rejects non-test Java files`() {
        assertFalse(isTestHeuristic("src/main/java/com/example/UserService.java"))
        assertFalse(isTestHeuristic("UserController.java"))
        assertFalse(isTestHeuristic("Utils.java"))
        assertFalse(isTestHeuristic("Application.java"))
    }

    @Test
    fun `test isTestHeuristic rejects non-test Kotlin files`() {
        assertFalse(isTestHeuristic("src/main/kotlin/com/example/UserService.kt"))
        assertFalse(isTestHeuristic("UserController.kt"))
        assertFalse(isTestHeuristic("Utils.kt"))
        assertFalse(isTestHeuristic("Application.kt"))
        assertFalse(isTestHeuristic("build.gradle.kts"))
        assertFalse(isTestHeuristic("settings.gradle.kts"))
    }

    @Test
    fun `test isTestHeuristic detects Java and Kotlin files in test directories`() {
        assertTrue(isTestHeuristic("src/test/java/Helper.java"))
        assertTrue(isTestHeuristic("src/test/kotlin/Helper.kt"))
        assertTrue(isTestHeuristic("src/tests/java/Setup.java"))
        assertTrue(isTestHeuristic("src/tests/kotlin/Setup.kt"))
        assertTrue(isTestHeuristic("test/integration/Service.java"))
        assertTrue(isTestHeuristic("tests/unit/Repository.kt"))
        assertTrue(isTestHeuristic("src/test/kotlin/Helper.kts"))
    }

    @Test
    fun `test isTestHeuristic handles mixed case Java test files`() {
        assertTrue(isTestHeuristic("UserServiceTEST.JAVA"))
        assertTrue(isTestHeuristic("AccountTest.Java"))
        assertTrue(isTestHeuristic("Src/Test/Java/Com/Example/UserTest.JAVA"))
    }

    @Test
    fun `test isTestHeuristic handles mixed case Kotlin test files`() {
        assertTrue(isTestHeuristic("UserServiceTEST.KT"))
        assertTrue(isTestHeuristic("AccountTest.Kt"))
        assertTrue(isTestHeuristic("Src/Test/Kotlin/Com/Example/UserTest.KT"))
        assertTrue(isTestHeuristic("UserServiceTEST.KTS"))
    }

    @Test
    fun `test isTestHeuristic with Windows paths for Java and Kotlin`() {
        assertTrue(isTestHeuristic("src\\test\\java\\UserServiceTest.java"))
        assertTrue(isTestHeuristic("src\\test\\kotlin\\UserServiceTest.kt"))
        assertTrue(isTestHeuristic("app\\src\\test\\java\\IntegrationTest.java"))
        assertTrue(isTestHeuristic("app\\src\\test\\kotlin\\IntegrationTest.kt"))
        assertTrue(isTestHeuristic("src\\test\\kotlin\\UserServiceTest.kts"))
    }
}
