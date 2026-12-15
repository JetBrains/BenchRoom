package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class EnglishLanguageFilterTest : RepositoryFilterTest() {

    private val filter = EnglishLanguageFilter()

    @Test
    fun `test validate returns true for English description`() = runTest {
        val repo = createMockRepository(description = "This is a purely English description.")
        val result = filter.validate(repo)
        assertTrue(result, "Should return true for English description")
    }

    @Test
    fun `test validate returns false for non-English description`() = runTest {
        // Using Chinese text as an example of non-English content
        val repo = createMockRepository(description = "该系列模型在通用中文基座模型")
        val result = filter.validate(repo)
        assertFalse(result, "Should return false for non-English description")
    }

    @Test
    fun `test animeko GitHub repo description`() = runTest {
        val repo = createMockRepository(description = "集找番、追番、看番的一站式弹幕追番平台，云收藏同步 (Bangumi)，离线缓存，BitTorrent，弹幕云过滤。100% Kotlin/Compose Multiplatform")
        val result = filter.validate(repo)
        assertFalse(result, "Should return false for a mostly non-English description")
    }

    @Test
    fun `test imageviewer GitHub repo description`() = runTest {
        val repo = createMockRepository(description = "A simple and customizable Android full-screen image viewer 一个简单且可自定义的Android全屏图像浏览器")
        val result = filter.validate(repo)
        assertFalse(result, "Should return false for a mostly non-English description")
    }

    @Test
    fun `test that other symbols such as slashes count as English`() = runTest {
        val repo = createMockRepository(description = "%/*$#@!()=_-.,<>[]';:\"{}\\")
        val result = filter.validate(repo)
        assertTrue(result, "Should return true for various symbols in the description.")
    }

    @Test
    fun `test presence of a single emoji in an english description`() = runTest {
        val repo = createMockRepository(description = "English with emojis 🚀")
        val result = filter.validate(repo)
        assertTrue(result, "Should return true for English description with an a emoji")
    }

    @Test
    fun `test presence of multiple emoji in a english description`() = runTest {
        val repo = createMockRepository(description = "👏🏻English 🚀with 😀emojis 👏🏿🙂‍↔️")
        val result = filter.validate(repo)
        assertTrue(result, "Should return true for English description with emojis")
    }

    @Test
    fun `test chinese single emojis in the description`() = runTest {
        val repo = createMockRepository(description = "个简单且可 🚀")
        val result = filter.validate(repo)
        assertFalse(result, "Should return false for non-English description with a single emoji")
    }

    @Test
    fun `test presence of multiple emoji in a chinese description`() = runTest {
        val repo = createMockRepository(description = "👏🏻云收藏同步 (Bangumi) 🚀，离线缓存 😀，BitTorrent，👏🏿🙂‍↔️")
        val result = filter.validate(repo)
        assertFalse(result, "Should return false for non-English description with multiple emojis")
    }

    @Test
    fun `test validate returns false for null description`() = runTest {
        val repo = createMockRepository(description = null)
        val result = filter.validate(repo)
        assertFalse(result, "Should return false for null description")
    }

    @Test
    fun `test validate returns false for empty description`() = runTest {
        val repo = createMockRepository(description = "")
        val result = filter.validate(repo)
        assertFalse(result, "Should return false for empty description")
    }
}
