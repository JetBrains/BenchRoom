package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import com.github.dockerjava.api.model.Frame
import com.github.dockerjava.api.model.StreamType
import kotlin.test.Test
import kotlin.test.assertEquals

class StdCollectorTest {

    private val stdout = StringBuilder()
    private val stderr = StringBuilder()
    private val collector = DockerContainerService.StdCollector(stdout, stderr, LoggerFactory.create(StdCollectorTest::class))

    @Test
    fun `a multi-byte character split across frames stays intact`() {
        val bytes = "é\n".toByteArray(Charsets.UTF_8)

        collector.onNext(Frame(StreamType.STDOUT, bytes.copyOfRange(0, 1)))
        collector.onNext(Frame(StreamType.STDOUT, bytes.copyOfRange(1, bytes.size)))
        collector.onComplete()

        assertEquals("é\n", stdout.toString())
    }

    @Test
    fun `each stream keeps its own text, including a last line without a newline`() {
        collector.onNext(Frame(StreamType.STDOUT, "a".toByteArray()))
        collector.onNext(Frame(StreamType.STDERR, "x\n".toByteArray()))
        collector.onNext(Frame(StreamType.STDOUT, "b\nc".toByteArray()))
        collector.onComplete()

        assertEquals("ab\nc", stdout.toString())
        assertEquals("x\n", stderr.toString())
    }
}
