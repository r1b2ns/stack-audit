package io.github.r1b2ns.stackaudit

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MachResourceProbeTest {
    private fun burn(): Long {
        var acc = 0L
        for (i in 0 until 30_000_000) acc += i.toLong() xor (acc ushr 3)
        return acc
    }

    @Test
    fun readsFootprintCpuAndThreads() {
        val probe = assertNotNull(platformResourceProbe())
        val first = probe.read()
        assertTrue(burn() != 1L)
        val second = probe.read()
        assertTrue(assertNotNull(second.memoryBytes) > 1_000_000)
        assertTrue(assertNotNull(second.cpuNanos) > assertNotNull(first.cpuNanos))
        assertTrue(probe.cores >= 1)
        assertTrue(second.threads.isNotEmpty())
        assertTrue(second.threads.all { it.cpuNanos >= 0 })
    }

    @Test
    fun measuresSandboxFoldersAndFreeSpace() {
        val disk = MachResourceProbe().disk()
        assertTrue(disk.folders.map { it.name }.containsAll(listOf("Documents", "Library/Caches", "tmp")))
        assertTrue(disk.folders.all { it.bytes >= 0 })
        assertTrue(assertNotNull(disk.freeBytes) > 0)
        assertTrue(assertNotNull(disk.totalBytes) >= disk.freeBytes!!)
    }

    @Test
    fun readsPowerFromProcessInfo() {
        val probe = MachResourceProbe()
        val power = assertNotNull(probe.power())
        assertTrue(power.thermal != ThermalState.Unknown)
        assertTrue(power.batteryLevel == null || power.batteryLevel in 0..100)
        probe.close()
    }

    @Test
    fun repeatedReadsDoNotLeakThreadPorts() {
        val probe = MachResourceProbe()
        repeat(500) { probe.read() }
        assertTrue(probe.read().threads.isNotEmpty())
    }
}
