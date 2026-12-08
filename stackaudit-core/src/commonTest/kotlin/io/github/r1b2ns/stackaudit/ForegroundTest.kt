package io.github.r1b2ns.stackaudit

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundTest {
    @Test
    fun trackerFollowsStartedActivities() {
        val tracker = ForegroundTracker(initial = false)
        assertFalse(tracker.foreground)
        assertTrue(tracker.started("a"))
        assertTrue(tracker.started("b"))
        assertTrue(tracker.stopped("a"))
        assertFalse(tracker.stopped("b"))
    }

    @Test
    fun activityStartedBeforeWatchingCountsUntilItStops() {
        val tracker = ForegroundTracker(initial = true)
        assertTrue(tracker.foreground)
        assertFalse(tracker.stopped("unknown"))
        assertTrue(tracker.started("a"))
    }

    private class CountingProbe : ResourceProbe {
        override val cores: Int = 1
        var reads = 0

        override fun read(): ProbeReading = ProbeReading(cpuNanos = reads * 1_000_000_000L, memoryBytes = (reads++).toLong())
    }

    @Test
    fun samplingWaitsWhileInBackgroundAndRestartsTheCpuBaseline() =
        runTest {
            val probe = CountingProbe()
            var clock = 0L
            val monitor = ResourceMonitor(probe, ResourceMonitoring(interval = 1.seconds, history = 60.seconds)) { clock }
            val active = MutableStateFlow(false)
            val job = monitor.start(backgroundScope, active)
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(0, probe.reads)
            active.value = true
            runCurrent()
            assertEquals(1, probe.reads)
            clock += 1_000
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(2, probe.reads)
            assertEquals(100.0, monitor.samples.value.last().cpuPercent)
            active.value = false
            clock += 1_000
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(2, probe.reads)
            clock += 60_000
            active.value = true
            runCurrent()
            assertEquals(3, probe.reads)
            assertNull(monitor.samples.value.last().cpuPercent)
            job.cancel()
        }
}
