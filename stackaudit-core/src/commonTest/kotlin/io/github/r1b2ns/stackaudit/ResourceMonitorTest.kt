package io.github.r1b2ns.stackaudit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class ResourceMonitorTest {
    private class FakeProbe(
        override val cores: Int,
        val readings: ArrayDeque<ProbeReading>,
    ) : ResourceProbe {
        override fun read(): ProbeReading = readings.removeFirst()
    }

    private var clock = 1_000L

    private fun monitor(
        cores: Int,
        vararg readings: ProbeReading,
        history: Int = 10,
    ) = ResourceMonitor(FakeProbe(cores, ArrayDeque(readings.toList())), ResourceMonitoring(interval = 1.seconds, history = history.seconds)) { clock }

    @Test
    fun firstSampleHasMemoryButNoCpu() {
        val sample = monitor(4, ProbeReading(cpuNanos = 10, memoryBytes = 500)).sample()
        assertNull(sample.cpuPercent)
        assertEquals(500, sample.memoryBytes)
        assertEquals(emptyList(), sample.threads)
    }

    @Test
    fun cpuIsShareOfAllCores() {
        val subject = monitor(4, ProbeReading(0, 1), ProbeReading(2_000_000_000, 1))
        subject.sample()
        clock += 1_000
        assertEquals(50.0, subject.sample().cpuPercent)
    }

    @Test
    fun cpuIsNullWhenTheProbeCannotReadIt() {
        val subject = monitor(1, ProbeReading(null, 1), ProbeReading(null, 1))
        subject.sample()
        clock += 1_000
        assertNull(subject.sample().cpuPercent)
    }

    @Test
    fun cpuPercentIsClamped() {
        assertEquals(100.0, ResourceMonitor.cpuPercent(5_000_000_000, 1_000, 1))
        assertEquals(0.0, ResourceMonitor.cpuPercent(-5, 1_000, 1))
        assertEquals(0.0, ResourceMonitor.cpuPercent(5, 0, 1))
    }

    @Test
    fun threadsAreRankedAndTheTailIsGrouped() {
        val before = (1..8).map { ThreadTime(it.toLong(), "t$it", 0) }
        val after = (1..8).map { ThreadTime(it.toLong(), "t$it", it * 10_000_000L) } + ThreadTime(99, "new", 900_000_000)
        val usage = ResourceMonitor.threadUsage(before, after, 1_000, 1)
        assertEquals(listOf("t8", "t7", "t6", "t5", "t4", "Other"), usage.map { it.name })
        assertEquals(6.0, usage.last().cpuPercent, 0.0001)
    }

    @Test
    fun idleThreadsAreDroppedAndUnnamedThreadsGoToOther() {
        val before = listOf(ThreadTime(1, "", 0), ThreadTime(2, "idle", 5), ThreadTime(3, "main", 0), ThreadTime(4, "", 0))
        val after = listOf(ThreadTime(1, "", 10_000_000), ThreadTime(2, "idle", 5), ThreadTime(3, "main", 50_000_000), ThreadTime(4, "", 20_000_000))
        val usage = ResourceMonitor.threadUsage(before, after, 1_000, 1)
        assertEquals(listOf("main", "Other"), usage.map { it.name })
        assertEquals(3.0, usage.last().cpuPercent, 0.0001)
    }

    @Test
    fun fewNamedThreadsAreListedWithoutOther() {
        val usage = ResourceMonitor.threadUsage(listOf(ThreadTime(1, "a", 0)), listOf(ThreadTime(1, "a", 10_000_000)), 1_000, 1)
        assertEquals(listOf("a"), usage.map { it.name })
    }

    @Test
    fun historyIsCapped() {
        val subject = monitor(1, *Array(20) { ProbeReading(it.toLong(), it.toLong()) }, history = 5)
        repeat(20) {
            subject.sample()
            clock += 1_000
        }
        assertEquals(6, subject.samples.value.size)
        assertEquals(19, subject.samples.value.last().memoryBytes)
    }

    @Test
    fun parsesProcStatWithSpacesInTheName() {
        val stat = "1234 (Dispatcher (1)) S 1 1234 0 0 -1 4194560 100 0 0 0 250 75 0 0 20 0 30 0"
        assertEquals("Dispatcher (1)", ProcStat.name(stat))
        assertEquals(325, ProcStat.cpuTicks(stat))
        assertNull(ProcStat.cpuTicks("garbage"))
    }

    @Test
    fun parsesStatmAndConvertsTicks() {
        assertEquals(51_200, ProcStat.residentPages("204800 51200 12000 10 0 90000 0\n"))
        assertNull(ProcStat.residentPages(""))
        assertEquals(30_000_000, ProcStat.ticksToNanos(3, 100))
    }

    @Test
    fun parsesProcIo() {
        val io = "rchar: 900\nwchar: 100\nsyscr: 3\nsyscw: 2\nread_bytes: 4096\nwrite_bytes: 8192\ncancelled_write_bytes: 0\n"
        assertEquals(4096L to 8192L, ProcStat.io(io))
        assertNull(ProcStat.io("rchar: 1"))
    }

    @Test
    fun samplesCarryDiskCounters() {
        val sample = monitor(1, ProbeReading(null, 1, diskReadBytes = 10, diskWriteBytes = 20)).sample()
        assertEquals(10L, sample.diskReadBytes)
        assertEquals(20L, sample.diskWriteBytes)
    }

    @Test
    fun diskIsMeasuredWithTheMonitorClock() {
        val probe =
            object : ResourceProbe {
                override val cores: Int = 1

                override fun read(): ProbeReading = ProbeReading(null, null)

                override fun disk(): DiskReading = DiskReading(listOf(FolderSize("cache", 30), FolderSize("files", 12)), 1_000, 5_000)
            }
        val subject = ResourceMonitor(probe, ResourceMonitoring()) { clock }
        assertNull(subject.disk.value)
        val usage = subject.measureDisk()
        assertEquals(DiskUsage(clock, listOf(FolderSize("cache", 30), FolderSize("files", 12)), 1_000, 5_000), usage)
        assertEquals(42L, usage?.appBytes)
        assertEquals(usage, subject.disk.value)
    }

    @Test
    fun probesWithoutDiskSupportGiveNull() {
        assertNull(monitor(1, ProbeReading(null, null)).measureDisk())
    }

    @Test
    fun configRejectsInvalidResourceSettings() {
        assertFailsWith<IllegalArgumentException> { StackAuditConfig.build { resources = ResourceMonitoring(interval = 0.seconds) } }
        assertFailsWith<IllegalArgumentException> { StackAuditConfig.build { resources = ResourceMonitoring(interval = 10.seconds, history = 5.seconds) } }
    }
}
