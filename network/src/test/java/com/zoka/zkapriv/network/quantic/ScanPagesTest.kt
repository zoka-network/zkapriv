package com.zoka.zkapriv.network.quantic

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ScanPagesTest {
    @Test fun farFromTheTipAStepTakesTenPages() {
        assertEquals((0 until 10).map { 1 + it * 100 }, ScanPlan.starts(1, 24_339))
    }

    @Test fun nearTheTipAStepTakesWhatIsLeft() {
        assertEquals(listOf(24_201, 24_301), ScanPlan.starts(24_201, 24_339))
        assertEquals(listOf(24_301), ScanPlan.starts(24_301, 24_339))
    }

    @Test fun inSyncAStepStillAsksForOnePageToLearnTheTip() {
        assertEquals(listOf(24_340), ScanPlan.starts(24_340, 24_339))
    }

    @Test fun theFollowingStepStartsRightAfterThisOne() {
        assertEquals((0 until 10).map { 1_001 + it * 100 }, ScanPlan.following(ScanPlan.starts(1, 24_339), 24_339))
        assertEquals(listOf(24_201, 24_301), ScanPlan.following(listOf(24_101), 24_339))
    }

    @Test fun nothingIsFetchedAheadOnceAStepReachesTheTip() {
        assertNull(ScanPlan.following(listOf(24_301), 24_339))
        assertNull(ScanPlan.following(listOf(24_201, 24_301), 24_339))
        assertNull(ScanPlan.following(listOf(24_340), 24_339))
    }

    @Test fun pagesComeBackInOrderWithAtMostTheParallelLimitAtOnce() = runBlocking {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val starts = (0 until 10).map { 1 + it * 100 }
        val pages = fetchInOrder(starts, parallel = 3) { from ->
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            // Las primeras tardan más: el orden no puede depender de quién termina antes.
            delay(if (from < 300) 60L else 10L)
            running.decrementAndGet()
            "page $from"
        }
        assertEquals(starts.map { "page $it" }, pages)
        assertEquals(3, most.get())
    }

    @Test fun oneFailedPageFailsTheStep() = runBlocking {
        val failure = runCatching {
            fetchInOrder(listOf(1, 101, 201), parallel = 3) { from ->
                if (from == 101) throw IllegalStateException("HTTP 502") else from
            }
        }.exceptionOrNull()
        assertEquals("HTTP 502", failure?.message)
    }

    @Test fun aBusyApiIsWaitedForBetweenOneAndFiveSeconds() {
        assertEquals(1_000L, QuanticWallet.busyPauseMillis(null))
        assertEquals(1_000L, QuanticWallet.busyPauseMillis("0"))
        assertEquals(3_000L, QuanticWallet.busyPauseMillis(" 3 "))
        assertEquals(5_000L, QuanticWallet.busyPauseMillis("120"))
        assertEquals(1_000L, QuanticWallet.busyPauseMillis("Wed, 21 Oct 2026 07:28:00 GMT"))
    }
}
