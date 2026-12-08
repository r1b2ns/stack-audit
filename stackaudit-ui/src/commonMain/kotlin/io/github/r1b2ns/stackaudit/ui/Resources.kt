package io.github.r1b2ns.stackaudit.ui

import io.github.r1b2ns.stackaudit.ResourceSample
import io.github.r1b2ns.stackaudit.ThreadUsage
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random

internal enum class ResourcePlatform { Android, Apple, Jvm }

internal expect val resourcePlatform: ResourcePlatform

internal enum class ResourceWindow(val title: String, val millis: Long) {
    OneMinute("1 min", 60_000),
    FiveMinutes("5 min", 300_000),
    FifteenMinutes("15 min", 900_000),
}

internal enum class ChargeState(val title: String) {
    Charging("Charging"),
    Unplugged("Unplugged"),
    Full("Full"),
}

internal enum class ThermalLevel(val title: String, val tone: Tone) {
    Nominal("Nominal", Tone.Green),
    Fair("Fair", Tone.Orange),
    Serious("Serious", Tone.Red),
    Critical("Critical", Tone.Red),
}

internal data class SimulatedSample(
    val timestamp: Long,
    val diskReadBytes: Long,
    val diskWriteBytes: Long,
    val batteryLevel: Int,
)

internal data class SizePart(
    val label: String,
    val bytes: Long,
)

internal data class FrameStats(
    val total: Int,
    val slowBuild: Int,
    val slowRaster: Int,
    val worstMs: Long,
)

internal data class ResourceAlert(
    val timestamp: Long,
    val title: String,
    val detail: String,
    val tone: Tone,
)

internal data class SimulatedSnapshot(
    val platform: ResourcePlatform,
    val samples: List<SimulatedSample>,
    val diskParts: List<SizePart>,
    val deviceFree: Long,
    val charge: ChargeState,
    val lowPower: Boolean,
    val thermal: ThermalLevel,
    val frames: FrameStats?,
    val alerts: List<ResourceAlert>,
) {
    val latest: SimulatedSample? get() = samples.lastOrNull()
    val appDiskBytes: Long get() = diskParts.sumOf { it.bytes }
}

internal object ResourceStats {
    fun <T> window(
        items: List<T>,
        window: ResourceWindow,
        now: Long,
        time: (T) -> Long,
    ): List<T> = items.filter { time(it) > now - window.millis && time(it) <= now }

    fun average(values: List<Double>): Double = if (values.isEmpty()) 0.0 else values.sum() / values.size

    fun peak(values: List<Double>): Double = values.maxOrNull() ?: 0.0

    fun percent(value: Double?): String = if (value == null) "–" else "${value.roundToInt()}%"

    fun rate(
        samples: List<SimulatedSample>,
        bytes: (SimulatedSample) -> Long,
    ): Long {
        if (samples.size < 2) return 0
        val first = samples.first()
        val last = samples.last()
        val elapsed = last.timestamp - first.timestamp
        if (elapsed <= 0) return 0
        val delta = max(0, bytes(last) - bytes(first))
        return (delta * 1000.0 / elapsed).roundToLong()
    }

    fun perSecond(bytes: Long): String = "${Presentation.bytes(bytes)}/s"

    fun batteryDrop(samples: List<SimulatedSample>): Int {
        if (samples.size < 2) return 0
        return max(0, samples.first().batteryLevel - samples.last().batteryLevel)
    }

    fun share(
        part: Long,
        total: Long,
    ): Float = if (total <= 0) 0f else (part.toDouble() / total).toFloat().coerceIn(0f, 1f)

    fun share(
        part: Double,
        total: Double,
    ): Float = if (total <= 0.0) 0f else (part / total).toFloat().coerceIn(0f, 1f)

    fun cpuValues(samples: List<ResourceSample>): List<Double> = samples.mapNotNull { it.cpuPercent }

    fun memoryValues(samples: List<ResourceSample>): List<Double> = samples.mapNotNull { it.memoryBytes?.let { bytes -> bytes / 1_000_000.0 } }

    fun visibleThreads(threads: List<ThreadUsage>): List<ThreadUsage> = threads.filter { it.cpuPercent >= 0.5 }

    fun memory(bytes: Long?): String = if (bytes == null) "–" else Presentation.bytes(bytes)
}

internal class SimulatedResourceFeed(
    private val platform: ResourcePlatform,
    seed: Int = 7,
    start: Long,
    private val interval: Long = 2_000,
    history: ResourceWindow = ResourceWindow.FifteenMinutes,
) {
    private val random = Random(seed)
    private val samples = ArrayList<SimulatedSample>()
    private var read = 0L
    private var written = 0L
    private var battery = 78.0
    private val alerts = ArrayList<ResourceAlert>()

    init {
        val count = (history.millis / interval).toInt()
        val first = start - count * interval
        for (index in 0 until count) step(first + index * interval)
        alerts += initialAlerts(start)
    }

    fun next(now: Long): SimulatedSnapshot {
        step(now)
        return snapshot()
    }

    fun snapshot(): SimulatedSnapshot =
        SimulatedSnapshot(
            platform = platform,
            samples = samples.toList(),
            diskParts = diskParts(),
            deviceFree = 38_400_000_000,
            charge = ChargeState.Unplugged,
            lowPower = false,
            thermal = ThermalLevel.Nominal,
            frames = FrameStats(total = 5_412, slowBuild = 38, slowRaster = 12, worstMs = 94),
            alerts = alerts.sortedByDescending { it.timestamp },
        )

    private fun step(timestamp: Long) {
        val spike = random.nextDouble() < 0.04
        read += (random.nextDouble() * 40_000).toLong() + if (spike) 900_000 else 0
        written += (random.nextDouble() * 12_000).toLong() + if (spike) 300_000 else 0
        battery = min(100.0, max(0.0, battery - 0.008))
        samples += SimulatedSample(timestamp, read, written, battery.roundToInt())
        val limit = (ResourceWindow.FifteenMinutes.millis / interval).toInt() + 1
        if (samples.size > limit) samples.removeAt(0)
    }

    private fun diskParts(): List<SizePart> =
        when (platform) {
            ResourcePlatform.Apple ->
                listOf(
                    SizePart("Documents", 12_400_000),
                    SizePart("Library/Caches", 86_200_000),
                    SizePart("Application Support", 31_900_000),
                    SizePart("tmp", 2_300_000),
                )
            else ->
                listOf(
                    SizePart("files", 14_800_000),
                    SizePart("cache", 92_600_000),
                    SizePart("databases", 27_300_000),
                    SizePart("shared_prefs", 180_000),
                )
        }

    private fun initialAlerts(now: Long): List<ResourceAlert> {
        val memory =
            when (platform) {
                ResourcePlatform.Apple -> ResourceAlert(now - 95_000, "Memory warning", "didReceiveMemoryWarning at 241 MB", Tone.Orange)
                else -> ResourceAlert(now - 95_000, "Memory trimmed", "onTrimMemory(RUNNING_LOW) at 241 MB", Tone.Orange)
            }
        val exit =
            when (platform) {
                ResourcePlatform.Apple -> ResourceAlert(now - 600_000, "Daily MetricKit report", "Peak memory 312 MB, 4.1 s of CPU in background", Tone.Blue)
                else -> ResourceAlert(now - 600_000, "Previous run ended", "ApplicationExitInfo: LOW_MEMORY", Tone.Red)
            }
        return listOf(
            ResourceAlert(now - 30_000, "CPU spike", "Above 80% for 6 s on main", Tone.Red),
            memory,
            ResourceAlert(now - 240_000, "Thermal state changed", "Nominal to Fair", Tone.Orange),
            exit,
        )
    }
}
