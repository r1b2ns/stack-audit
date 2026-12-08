package io.github.r1b2ns.stackaudit.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResourcesTest {
    private val base = 1_700_000_000_000

    private fun sample(
        offset: Long,
        cpu: Double = 10.0,
        read: Long = 0,
        written: Long = 0,
        battery: Int = 80,
    ) = ResourceSample(base + offset, cpu, 100_000_000, read, written, battery)

    @Test
    fun windowKeepsOnlyRecentSamples() {
        val samples = listOf(sample(-120_000), sample(-60_000), sample(-30_000), sample(0))
        val result = ResourceStats.window(samples, ResourceWindow.OneMinute, base)
        assertEquals(listOf(base - 30_000, base), result.map { it.timestamp })
    }

    @Test
    fun averageAndPeakHandleEmptyLists() {
        assertEquals(0.0, ResourceStats.average(emptyList()))
        assertEquals(0.0, ResourceStats.peak(emptyList()))
        assertEquals(20.0, ResourceStats.average(listOf(10.0, 30.0)))
        assertEquals(30.0, ResourceStats.peak(listOf(10.0, 30.0)))
    }

    @Test
    fun percentRounds() {
        assertEquals("13%", ResourceStats.percent(12.6))
        assertEquals("0%", ResourceStats.percent(0.2))
    }

    @Test
    fun rateIsBytesPerSecondAcrossTheWindow() {
        val samples = listOf(sample(0, read = 1_000), sample(10_000, read = 21_000))
        assertEquals(2_000, ResourceStats.rate(samples) { it.diskReadBytes })
        assertEquals("2 KB/s", ResourceStats.perSecond(2_000))
    }

    @Test
    fun rateIsZeroWithoutEnoughSamples() {
        assertEquals(0, ResourceStats.rate(listOf(sample(0, read = 500))) { it.diskReadBytes })
        assertEquals(0, ResourceStats.rate(listOf(sample(0, read = 500), sample(0, read = 900))) { it.diskReadBytes })
    }

    @Test
    fun batteryDropIgnoresCharging() {
        assertEquals(3, ResourceStats.batteryDrop(listOf(sample(0, battery = 80), sample(1_000, battery = 77))))
        assertEquals(0, ResourceStats.batteryDrop(listOf(sample(0, battery = 70), sample(1_000, battery = 75))))
    }

    @Test
    fun shareIsClamped() {
        assertEquals(0f, ResourceStats.share(10, 0))
        assertEquals(0.5f, ResourceStats.share(5, 10))
        assertEquals(1f, ResourceStats.share(20, 10))
    }

    @Test
    fun prototypeFeedFillsHistoryAndStaysInBounds() {
        val feed = PrototypeResourceFeed(ResourcePlatform.Android, start = base, interval = 2_000)
        val snapshot = feed.snapshot()
        assertEquals(450, snapshot.samples.size)
        assertTrue(snapshot.samples.all { it.cpuPercent in 0.0..100.0 })
        assertTrue(snapshot.samples.all { it.memoryBytes in 140_000_000L..300_000_000L })
        assertTrue(snapshot.samples.zipWithNext().all { (a, b) -> b.diskReadBytes >= a.diskReadBytes })
    }

    @Test
    fun prototypeFeedAdvancesAndCapsHistory() {
        val feed = PrototypeResourceFeed(ResourcePlatform.Apple, start = base, interval = 2_000)
        var snapshot = feed.snapshot()
        repeat(10) { snapshot = feed.next(base + (it + 1) * 2_000L) }
        assertEquals(base + 20_000, snapshot.latest?.timestamp)
        assertTrue(snapshot.samples.size <= 451)
    }

    @Test
    fun prototypeFeedUsesPlatformLabels() {
        val apple = PrototypeResourceFeed(ResourcePlatform.Apple, start = base).snapshot()
        val android = PrototypeResourceFeed(ResourcePlatform.Android, start = base).snapshot()
        assertEquals("Available before limit", apple.memoryHeadroom?.label)
        assertEquals("Java heap limit", android.memoryHeadroom?.label)
        assertTrue(apple.diskParts.any { it.label == "Library/Caches" })
        assertTrue(android.diskParts.any { it.label == "shared_prefs" })
        assertEquals(apple.diskParts.sumOf { it.bytes }, apple.appDiskBytes)
    }

    @Test
    fun alertsAreNewestFirst() {
        val alerts = PrototypeResourceFeed(ResourcePlatform.Android, start = base).snapshot().alerts
        assertEquals(alerts.sortedByDescending { it.timestamp }, alerts)
    }

    @Test
    fun monitorTabSitsBeforeSettings() {
        assertEquals(Tab.Settings.ordinal - 1, Tab.Monitor.ordinal)
    }
}
