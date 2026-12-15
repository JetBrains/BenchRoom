package org.jetbrains.research.benchmark.assistant.testutils

import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import java.nio.file.Path
import java.nio.file.Paths

fun getResourcePath(path: String): Path =
    object {}::class.java.classLoader
        .getResource(path)
        ?.toURI()
        ?.let { Paths.get(it) }
        ?: error("Test resource not found: $path")


val calculatorZipPath = getResourcePath("dockerfiles/calculator/calculator.zip")

const val CALCULATOR_BASE_COMMIT = "35708c2c63ff29bbb4a3a90f3ffd6ef936c87c11"
const val CALCULATOR_INITIAL_COMMIT = "6d5526f5c53e5d0a243f91babc9be6bb0c15aac8"

fun calculatorRepository(
    commit: String = CALCULATOR_BASE_COMMIT,
    dockerFileContent: String = getResourcePath("dockerfiles/calculator/Dockerfile").toFile().readText() + "\n" + """
        RUN git clone /root/calculator .
        RUN git checkout $commit
    """.trimIndent()
) = SWETask.Repository(
    owner = "calculator",
    name = "calculator",
    commit = commit,
    version = "1",
    environment = Environment(
        dockerFileContent = dockerFileContent,
        imageUrl = "calculator-calculator-1",
    )

)

fun calculatorPullRequest(
    codePatch: String = """
            diff --git a/src/main/kotlin/Main.kt b/src/main/kotlin/Main.kt
            index 2978653..f0a10ae 100644
            --- a/src/main/kotlin/Main.kt
            +++ b/src/main/kotlin/Main.kt
            @@ -11,7 +11,7 @@ fun sum(values: Array<Int>?): Int {
             
             fun product(values: Array<Int>?): Int {
                 var result = 1
            -    if (values == null) return 0
            +    if (values == null) return 1
                 for (value in values) {
                     result *= value
                 }
                 
        """.trimIndent(),
    testPatch: String = """
            diff --git a/src/test/kotlin/ProductTest.kt b/src/test/kotlin/ProductTest.kt
            new file mode 100644
            index 0000000..fc5b428
            --- /dev/null
            +++ b/src/test/kotlin/ProductTest.kt
            @@ -0,0 +1,11 @@
            +import org.example.product
            +import kotlin.test.Test
            +import kotlin.test.assertEquals
            +
            +class ProductTest {
            +
            +    @Test
            +    fun testProductOfNull() {
            +        assertEquals(1, product(null))
            +    }
            +}
            \ No newline at end of file
            diff --git a/src/test/kotlin/SumTest.kt b/src/test/kotlin/SumTest.kt
            index af20b05..295fdf8 100644
            --- a/src/test/kotlin/SumTest.kt
            +++ b/src/test/kotlin/SumTest.kt
            @@ -28,4 +28,9 @@ class SumTest {
                 fun testProduct() {
                     assertEquals(8, product(arrayOf(4, 2)))
                 }
            +
            +    @Test
            +    fun testProduct2() {
            +        assertEquals(9, product(arrayOf(3, 3)))
            +    }
             }
            \ No newline at end of file
        """.trimIndent(),
) = SWETask.CodeChange(
    changeId = "1",
    codePatch = codePatch,
    testPatch = testPatch,
    createdAt = Instant.parse("2023-01-01T12:00:00+00:00"),
    resolvingIssueIds = listOf("123")
)

/**
 * Test task for the calculator project that should be accepted.
 */
fun calculatorSWETask(
    instanceId: String = "calculator_calculator_1",
    repository: SWETask.Repository = calculatorRepository(),
    codeChange: SWETask.CodeChange = calculatorPullRequest(),
    failToPass: List<String> = listOf(),
    passToPass: List<String> = listOf(),
) = SWETask(
    instanceId = instanceId,
    repository = repository,
    codeChange = codeChange,
    problemContext = SWETask.ProblemContext(
        problemStatement = "Make sure that the product of a null array is 1",
        hintsText = "Look at the sum function",
    ),
    tests = SWETask.Tests(
        failToPass = failToPass.map { TestSuite(it, "mvn test -Dtest=$it") },
        passToPass = passToPass.map { TestSuite(it, "mvn test -Dtest=$it") }
    )
)

