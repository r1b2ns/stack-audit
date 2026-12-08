package io.github.r1b2ns.stackaudit.ui

import io.github.r1b2ns.stackaudit.AuditEventSummary
import io.github.r1b2ns.stackaudit.Category
import io.github.r1b2ns.stackaudit.ResourceSample
import io.github.r1b2ns.stackaudit.ThreadUsage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResourcesTest {
    private val base = 1_700_000_000_000

    private fun simulated(
        offset: Long,
        read: Long = 0,
        written: Long = 0,
        battery: Int = 80,
    ) = SimulatedSample(base + offset, read, written, battery)

    private fun live(
        offset: Long,
        cpu: Double? = 10.0,
        memory: Long? = 100_000_000,
    ) = ResourceSample(base + offset, cpu, memory)

    @Test
    fun windowKeepsOnlyRecentItems() {
        val samples = listOf(live(-120_000), live(-60_000), live(-30_000), live(0))
        val result = ResourceStats.window(samples, ResourceWindow.OneMinute, base) { it.timestamp }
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
    fun percentRoundsAndShowsADashWhenUnknown() {
        assertEquals("13%", ResourceStats.percent(12.6))
        assertEquals("0%", ResourceStats.percent(0.2))
        assertEquals("–", ResourceStats.percent(null))
    }

    @Test
    fun liveValuesSkipMissingReadings() {
        val samples = listOf(live(0, cpu = null, memory = 2_000_000), live(1, cpu = 40.0, memory = null))
        assertEquals(listOf(40.0), ResourceStats.cpuValues(samples))
        assertEquals(listOf(2.0), ResourceStats.memoryValues(samples))
        assertEquals("–", ResourceStats.memory(null))
        assertEquals("2 MB", ResourceStats.memory(2_000_000))
    }

    @Test
    fun threadsBelowHalfAPercentAreHidden() {
        val threads = listOf(ThreadUsage("main", 4.0), ThreadUsage("Other", 0.4), ThreadUsage("io", 0.5))
        assertEquals(listOf("main", "io"), ResourceStats.visibleThreads(threads).map { it.name })
    }

    @Test
    fun rateIsBytesPerSecondAcrossTheWindow() {
        val samples = listOf(simulated(0, read = 1_000), simulated(10_000, read = 21_000))
        assertEquals(2_000, ResourceStats.rate(samples) { it.diskReadBytes })
        assertEquals("2 KB/s", ResourceStats.perSecond(2_000))
    }

    @Test
    fun rateIsZeroWithoutEnoughSamples() {
        assertEquals(0, ResourceStats.rate(listOf(simulated(0, read = 500))) { it.diskReadBytes })
        assertEquals(0, ResourceStats.rate(listOf(simulated(0, read = 500), simulated(0, read = 900))) { it.diskReadBytes })
    }

    @Test
    fun batteryDropIgnoresCharging() {
        assertEquals(3, ResourceStats.batteryDrop(listOf(simulated(0, battery = 80), simulated(1_000, battery = 77))))
        assertEquals(0, ResourceStats.batteryDrop(listOf(simulated(0, battery = 70), simulated(1_000, battery = 75))))
    }

    @Test
    fun shareIsClamped() {
        assertEquals(0f, ResourceStats.share(10, 0))
        assertEquals(0.5f, ResourceStats.share(5, 10))
        assertEquals(1f, ResourceStats.share(20, 10))
        assertEquals(0.25f, ResourceStats.share(1.0, 4.0))
        assertEquals(0f, ResourceStats.share(1.0, 0.0))
    }

    @Test
    fun simulatedFeedFillsHistoryWithGrowingCounters() {
        val snapshot = SimulatedResourceFeed(ResourcePlatform.Android, start = base, interval = 2_000).snapshot()
        assertEquals(450, snapshot.samples.size)
        assertTrue(snapshot.samples.zipWithNext().all { (a, b) -> b.diskReadBytes >= a.diskReadBytes })
        assertTrue(snapshot.samples.all { it.batteryLevel in 0..100 })
    }

    @Test
    fun simulatedFeedAdvancesAndCapsHistory() {
        val feed = SimulatedResourceFeed(ResourcePlatform.Apple, start = base, interval = 2_000)
        var snapshot = feed.snapshot()
        repeat(10) { snapshot = feed.next(base + (it + 1) * 2_000L) }
        assertEquals(base + 20_000, snapshot.latest?.timestamp)
        assertTrue(snapshot.samples.size <= 451)
    }

    @Test
    fun simulatedFeedUsesPlatformFolders() {
        val apple = SimulatedResourceFeed(ResourcePlatform.Apple, start = base).snapshot()
        val android = SimulatedResourceFeed(ResourcePlatform.Android, start = base).snapshot()
        assertTrue(apple.diskParts.any { it.label == "Library/Caches" })
        assertTrue(android.diskParts.any { it.label == "shared_prefs" })
        assertEquals(apple.diskParts.sumOf { it.bytes }, apple.appDiskBytes)
    }

    @Test
    fun pressureToneFollowsTheLevelInTheTitle() {
        assertEquals(Tone.Red, ResourceStats.pressureTone("Memory pressure (critical) at 240 MB"))
        assertEquals(Tone.Orange, ResourceStats.pressureTone("Memory pressure (low)"))
        assertEquals(Tone.Blue, ResourceStats.pressureTone("Memory pressure (moderate)"))
    }

    @Test
    fun resourceEventsHaveTheirOwnLabels() {
        val event = AuditEventSummary("1", base, null, Category.Resource, "memory", "Memory pressure (low) at 157.8 MB", null, null, null)
        assertEquals("Resources", Presentation.categoryTitle(Category.Resource))
        assertEquals(Tone.Red, Presentation.categoryTone(Category.Resource))
        assertEquals("MEM", Presentation.method(event))
        assertEquals("Warning", Presentation.statusText(event))
    }

    @Test
    fun monitorTabSitsBeforeSettings() {
        assertEquals(Tab.Settings.ordinal - 1, Tab.Monitor.ordinal)
    }
}
