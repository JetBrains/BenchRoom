package org.jetbrains.research.benchmark.assistant.testutils

import org.jetbrains.research.benchmark.assistant.docker.DockerContainer

/** Commits and patches of the calculator project baked into the `calculator-test` image at `/root/calculator`. */
object CalculatorFixtures {
    const val INITIAL_COMMIT = "6d5526f5c53e5d0a243f91babc9be6bb0c15aac8"

    // sum(null) returns 0 here; product() does not exist yet.
    const val SUM_NULL_SAFE_COMMIT = "76e976e23f6d8b61f90482ab2b26ef3881c686ef"

    // product() does not exist yet, so uncompilableTestPatch does not compile.
    const val COMMIT_WITHOUT_PRODUCT = "753f9376ce892feae96d52432d580296e5856090"

    // product() returns 0 for null here; testedCodePatch makes it return 1.
    const val BASE_COMMIT = "35708c2c63ff29bbb4a3a90f3ffd6ef936c87c11"

    val testedCodePatch = """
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

    """.trimIndent()

    val failToPassAndPassToPassTestPatch = """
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
    """.trimIndent()

    val uncompilableTestPatch = """
        diff --git a/src/test/kotlin/SumTest.kt b/src/test/kotlin/SumTest.kt
        index 2199f92..af20b05 100644
        --- a/src/test/kotlin/SumTest.kt
        +++ b/src/test/kotlin/SumTest.kt
        @@ -1,3 +1,4 @@
        +import org.example.product
         import org.example.sum
         import kotlin.test.Test
         import kotlin.test.assertEquals
        @@ -22,4 +23,9 @@ class SumTest {
             fun testSum3() {
                 assertEquals(8, sum(arrayOf(4, 4)))
             }
        +
        +    @Test
        +    fun testProduct() {
        +        assertEquals(8, product(arrayOf(4, 2)))
        +    }
         }
        \ no newline at end of file
    """.trimIndent()

    // Applies cleanly but leaves product(null) returning 0.
    val ineffectiveCodePatch = """
        diff --git a/src/main/kotlin/Main.kt b/src/main/kotlin/Main.kt
        index 2978653..efb60ae 100644
        --- a/src/main/kotlin/Main.kt
        +++ b/src/main/kotlin/Main.kt
        @@ -10,7 +10,7 @@ fun sum(values: Array<Int>?): Int {
         }
         
         fun product(values: Array<Int>?): Int {
        -    var result = 1
        +    var result = 1 // neutral element
             if (values == null) return 0
             for (value in values) {
                 result *= value

    """.trimIndent()

    // Fixes product(null) like testedCodePatch, and makes sum(null) return 1, which breaks SumTest.
    val codePatchBreakingSum = """
        diff --git a/src/main/kotlin/Main.kt b/src/main/kotlin/Main.kt
        index 2978653..7e8d711 100644
        --- a/src/main/kotlin/Main.kt
        +++ b/src/main/kotlin/Main.kt
        @@ -2,7 +2,7 @@ package org.example
         
         fun sum(values: Array<Int>?): Int {
             var result = 0
        -    if (values == null) return 0
        +    if (values == null) return 1
             for (value in values) {
                 result += value
             }
        @@ -11,7 +11,7 @@ fun sum(values: Array<Int>?): Int {
         
         fun product(values: Array<Int>?): Int {
             var result = 1
        -    if (values == null) return 0
        +    if (values == null) return 1
             for (value in values) {
                 result *= value
             }

    """.trimIndent()

    val onlyPassingTestPatch = """
        diff --git a/src/test/kotlin/SumTest.kt b/src/test/kotlin/SumTest.kt
        index 261bee3..2199f92 100644
        --- a/src/test/kotlin/SumTest.kt
        +++ b/src/test/kotlin/SumTest.kt
        @@ -17,4 +17,9 @@ class SumTest {
             fun testSum2() {
                 assertEquals(5, sum(arrayOf(1, 2, 2)))
             }
        +
        +    @Test
        +    fun testSum3() {
        +        assertEquals(8, sum(arrayOf(4, 4)))
        +    }
         }
        \ No newline at end of file
         """.trimIndent()

    val passToPassTestPatch = """
        diff --git a/src/test/kotlin/SumTest.kt b/src/test/kotlin/SumTest.kt
        index 702613b..a404c10 100644
        --- a/src/test/kotlin/SumTest.kt
        +++ b/src/test/kotlin/SumTest.kt
        @@ -7,4 +7,9 @@ class SumTest {
             fun testSum() {
                 assertEquals(10, sum(arrayOf(4, 6)))
             }
        +
        +    @Test
        +    fun testNull() {
        +        assertEquals(0, sum(null))
        +    }
         }
        \ No newline at end of file
         """.trimIndent()

    val failingTestPatch = passToPassTestPatch

    val nonTestedCodePatch = """
        diff --git a/src/main/kotlin/Main.kt b/src/main/kotlin/Main.kt
        index c976a3a..2978653 100644
        --- a/src/main/kotlin/Main.kt
        +++ b/src/main/kotlin/Main.kt
        @@ -7,4 +7,13 @@ fun sum(values: Array<Int>?): Int {
                 result += value
             }
             return result
        +}
        +
        +fun product(values: Array<Int>?): Int {
        +    var result = 1
        +    if (values == null) return 0
        +    for (value in values) {
        +        result *= value
        +    }
        +    return result
         }
        \ No newline at end of file
    """.trimIndent()

    val codePatchNecessaryForTestPatchCompilation = nonTestedCodePatch

    val unapplicableTestPatch = """
        diff --git a/src/test/kotlin/SumTest.kt b/src/test/kotlin/SumTest.kt
        index abc1234..def5678 100644
        --- a/src/test/kotlin/SumTest.kt
        +++ b/src/test/kotlin/SumTest.kt
        @@ -1,3 +1,4 @@
         XXXXXXX_context_that_does_not_exist
         YYYYYYY_context_that_does_not_exist
         ZZZZZZZ_context_that_does_not_exist
        +new line
    """.trimIndent()

    val unapplicableCodePatch = """
        diff --git a/src/main/kotlin/Main.kt b/src/main/kotlin/Main.kt
        index abc1234..def5678 100644
        --- a/src/main/kotlin/Main.kt
        +++ b/src/main/kotlin/Main.kt
        @@ -1,3 +1,4 @@
         XXXXXXX_context_that_does_not_exist
         YYYYYYY_context_that_does_not_exist
         ZZZZZZZ_context_that_does_not_exist
        +new line
    """.trimIndent()



    val failToPassAndAlwaysFailingTestPatch = """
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
        diff --git a/src/test/kotlin/AlwaysFailingTest.kt b/src/test/kotlin/AlwaysFailingTest.kt
        new file mode 100644
        index 0000000..056f4c2
        --- /dev/null
        +++ b/src/test/kotlin/AlwaysFailingTest.kt
        @@ -0,0 +1,9 @@
        +import kotlin.test.Test
        +import kotlin.test.assertEquals
        +
        +class AlwaysFailingTest {
        +    @Test
        +    fun testAlwaysFails() {
        +        assertEquals(1, 2)
        +    }
        +}
        \ No newline at end of file
    """.trimIndent()

    // Based on testedCodePatch but introduces a compilation error
    val codePatchThatBreaksBuild = """
        diff --git a/src/main/kotlin/Main.kt b/src/main/kotlin/Main.kt
        index 2978653..f0a10ae 100644
        --- a/src/main/kotlin/Main.kt
        +++ b/src/main/kotlin/Main.kt
        @@ -11,7 +11,7 @@ fun sum(values: Array<Int>?): Int {

         fun product(values: Array<Int>?): Int {
             var result = 1
        -    if (values == null) return 0
        +    if (values == null) return <Error>
             for (value in values) {
                 result *= value
             }

    """.trimIndent()
}

/**
 * Applies the patches and reverts them again, so the container's history records both patch
 * applications while the project is back at its base commit, as after the agent's run.
 */
suspend fun DockerContainer.applyAndRevertPatches(testPatch: String?, codePatch: String?) {
    testPatch?.let { applyPatch(it, isTest = true) }
    codePatch?.let { applyPatch(it, isTest = false) }
    if (testPatch == null && codePatch == null) return
    val changedFiles = getUncommittedChanges()
        .lines()
        .map { it.trim().substringAfter(" ") }
        .filter { it.isNotBlank() }
        .toSet()
    revertFilesToHead(changedFiles)
}
