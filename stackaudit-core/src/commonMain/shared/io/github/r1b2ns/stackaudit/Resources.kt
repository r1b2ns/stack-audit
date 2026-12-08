package io.github.r1b2ns.stackaudit

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

public class ResourceMonitoring(
    public val enabled: Boolean = true,
    public val interval: Duration = 2.seconds,
    public val history: Duration = 15.minutes,
    public val pauseInBackground: Boolean = true,
    public val diskInterval: Duration = 5.minutes,
)

public data class ThreadUsage(
    val name: String,
    val cpuPercent: Double,
)

public data class ResourceSample(
    val timestamp: Long,
    val cpuPercent: Double?,
    val memoryBytes: Long?,
    val threads: List<ThreadUsage> = emptyList(),
    val diskReadBytes: Long? = null,
    val diskWriteBytes: Long? = null,
    val power: PowerState? = null,
)

public enum class ChargeState { Charging, Full, Unplugged, Unknown }

public data class PowerState(
    val batteryLevel: Int?,
    val charge: ChargeState,
    val lowPower: Boolean,
    val thermal: ThermalState,
)

public data class FolderSize(
    val name: String,
    val bytes: Long,
)

public data class DiskUsage(
    val timestamp: Long,
    val folders: List<FolderSize>,
    val freeBytes: Long?,
    val totalBytes: Long?,
) {
    val appBytes: Long get() = folders.sumOf { it.bytes }
}

public data class FrameStats(
    val total: Long,
    val slowBuild: Long,
    val slowRaster: Long,
    val worstMs: Long,
) {
    public operator fun plus(other: FrameStats): FrameStats =
        FrameStats(total + other.total, slowBuild + other.slowBuild, slowRaster + other.slowRaster, maxOf(worstMs, other.worstMs))
}

public data class ExitRecord(
    val timestamp: Long,
    val reason: String,
    val description: String? = null,
    val memoryBytes: Long? = null,
)
