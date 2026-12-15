package org.jetbrains.research.benchmark.assistant.docker

import com.github.dockerjava.api.model.Frame
import com.github.dockerjava.api.model.StreamType
import kotlin.test.Test
import kotlin.test.assertEquals

class MergedOutputCollectorTest {

    @Test
    fun `partial lines from both streams stay in arrival order`() {
        val output = collect(stdout("A"), stderr("B\n"), stdout("C\n"))

        assertEquals("AB\nC\n", output)
    }

    @Test
    fun `a multi-byte character split across frames stays intact`() {
        val bytes = "é".toByteArray(Charsets.UTF_8)

        val output = collect(Frame(StreamType.STDOUT, byteArrayOf(bytes[0])), Frame(StreamType.STDOUT, byteArrayOf(bytes[1])))

        assertEquals("é", output)
    }

    private fun collect(vararg frames: Frame): String {
        val collector = MergedOutputCollector()
        frames.forEach { collector.onNext(it) }
        return collector.output()
    }

    private fun stdout(text: String) = Frame(StreamType.STDOUT, text.toByteArray())

    private fun stderr(text: String) = Frame(StreamType.STDERR, text.toByteArray())
}
