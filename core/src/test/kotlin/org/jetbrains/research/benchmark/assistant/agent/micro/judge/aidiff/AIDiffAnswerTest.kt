package org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff

import kotlin.test.Test
import kotlin.test.assertEquals

class AIDiffAnswerTest {

    @Test
    fun `yes and no are read regardless of case and surrounding whitespace`() {
        assertEquals(DiffVerdict.Decided(passes = true, reasoning = "r"), AIDiffAnswer(reasoning = "r", answer = " Yes ").toVerdict())
        assertEquals(DiffVerdict.Decided(passes = false, reasoning = "r"), AIDiffAnswer(reasoning = "r", answer = "NO").toVerdict())
    }

    @Test
    fun `any other answer is undecided`() {
        assertEquals(DiffVerdict.Undecided, AIDiffAnswer(reasoning = "r", answer = "probably").toVerdict())
    }
}
