package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ResolverChainTest {
    private val m31 = ResolvedObject("M 31", emptyList(), 10.68, 41.27, ObjectType.GALAXY, "Galaxy", "G", "fake")

    private class Fake(override val name: String, var answer: suspend () -> ResolveOutcome) : NameResolver {
        var calls = 0
        override suspend fun resolve(name: ObjectName): ResolveOutcome { calls++; return answer() }
    }

    private fun found() = ResolveOutcome.Found(m31)

    @Test
    fun firstFoundWinsAndLaterSourcesAreNotAsked() = runTest {
        val a = Fake("a") { ResolveOutcome.NotFound }
        val b = Fake("b") { found() }
        val c = Fake("c") { error("not asked") }
        val result = ResolverChain(listOf(a, b, c)).resolve(name("M 31"))
        assertIs<ResolveOutcome.Found>(result.outcome)
        assertEquals(0, c.calls)
        assertEquals(listOf("a: not found", "b: found M 31"), result.attempts.map { "${it.resolver}: ${it.outcome}" })
    }

    @Test
    fun aFailingSourceFallsThroughToTheNext() = runTest {
        val result = ResolverChain(listOf(Fake("sesame") { ResolveOutcome.Unavailable("HTTP 503") }, Fake("ned") { found() }))
            .resolve(name("M 31"))
        assertIs<ResolveOutcome.Found>(result.outcome)
    }

    @Test
    fun aSlowSourceTimesOutAndFallsThrough() = runTest {
        val slow = Fake("slow") { delay(60.seconds); found() }
        val result = ResolverChain(listOf(slow, Fake("fast") { found() }), timeout = 5.seconds).resolve(name("M 31"))
        assertEquals("fast", result.attempts.last().resolver)
        assertEquals("unavailable: no answer within 5s", result.attempts.first().outcome)
    }

    @Test
    fun notFoundOnlyWhenEverySourceAnswered() = runTest {
        val allAnswered = ResolverChain(listOf(Fake("a") { ResolveOutcome.NotFound }, Fake("b") { ResolveOutcome.NotFound }))
        assertEquals(ResolveOutcome.NotFound, allAnswered.resolve(name("x")).outcome)

        val oneDown = ResolverChain(listOf(Fake("a") { ResolveOutcome.NotFound }, Fake("b") { ResolveOutcome.Unavailable("down") }))
        assertIs<ResolveOutcome.Unavailable>(oneDown.resolve(name("x")).outcome)
    }

    @Test
    fun aSourceThatKeepsFailingIsSkippedForAWhile() = runTest {
        val time = TestTimeSource()
        val down = Fake("down") { ResolveOutcome.Unavailable("HTTP 503") }
        val chain = ResolverChain(listOf(down, Fake("ned") { found() }), failuresToOpen = 3, openFor = 5.minutes, timeSource = time)

        repeat(3) { chain.resolve(name("M 31")) }
        assertEquals(3, down.calls)

        val skipped = chain.resolve(name("M 31"))
        assertEquals(3, down.calls)
        assertEquals("skipped: failing recently", skipped.attempts.first().outcome)
        assertIs<ResolveOutcome.Found>(skipped.outcome)

        // After the pause one request tests it again; it still fails, so it is skipped again at once.
        time += 5.minutes
        chain.resolve(name("M 31"))
        assertEquals(4, down.calls)
        chain.resolve(name("M 31"))
        assertEquals(4, down.calls)

        // Once it recovers, it is asked every time again.
        time += 5.minutes
        down.answer = { found() }
        chain.resolve(name("M 31"))
        chain.resolve(name("M 31"))
        assertEquals(6, down.calls)
    }
}
