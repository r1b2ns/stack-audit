package io.github.r1b2ns.stackaudit.ui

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

internal data class ResourceSample(
    val timestamp: Long,
    val cpuPercent: Double,
    val memoryBytes: Long,
    val diskReadBytes: Long,
    val diskWriteBytes: Long,
    val batteryLevel: Int,
)

internal data class UsagePart(
    val label: String,
    val value: Double,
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

internal data class ResourceSnapshot(
    val platform: ResourcePlatform,
    val samples: List<ResourceSample>,
    val threads: List<UsagePart>,
    val memoryParts: List<SizePart>,
    val memoryHeadroom: SizePart?,
    val diskParts: List<SizePart>,
    val deviceFree: Long,
    val charge: ChargeState,
    val lowPower: Boolean,
    val thermal: ThermalLevel,
    val frames: FrameStats?,
    val alerts: List<ResourceAlert>,
) {
    val latest: ResourceSample? get() = samples.lastOrNull()
    val appDiskBytes: Long get() = diskParts.sumOf { it.bytes }
}

internal object ResourceStats {
    fun window(
        samples: List<ResourceSample>,
        window: ResourceWindow,
        now: Long,
    ): List<ResourceSample> = samples.filter { it.timestamp > now - window.millis && it.timestamp <= now }

    fun average(values: List<Double>): Double = if (values.isEmpty()) 0.0 else values.sum() / values.size

    fun peak(values: List<Double>): Double = values.maxOrNull() ?: 0.0

    fun percent(value: Double): String = "${value.roundToInt()}%"

    fun rate(
        samples: List<ResourceSample>,
        bytes: (ResourceSample) -> Long,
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

    fun batteryDrop(samples: List<ResourceSample>): Int {
        if (samples.size < 2) return 0
        return max(0, samples.first().batteryLevel - samples.last().batteryLevel)
    }

    fun share(
        part: Long,
        total: Long,
    ): Float = if (total <= 0) 0f else (part.toDouble() / total).toFloat().coerceIn(0f, 1f)

    fun memoryValues(samples: List<ResourceSample>): List<Double> = samples.map { it.memoryBytes / 1_000_000.0 }

    fun cpuValues(samples: List<ResourceSample>): List<Double> = samples.map { it.cpuPercent }
}

internal class PrototypeResourceFeed(
    private val platform: ResourcePlatform,
    seed: Int = 7,
    start: Long,
    private val interval: Long = 2_000,
    history: ResourceWindow = ResourceWindow.FifteenMinutes,
) {
    private val random = Random(seed)
    private val samples = ArrayList<ResourceSample>()
    private var cpu = 9.0
    private var memory = 182_000_000.0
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

    fun next(now: Long): ResourceSnapshot {
        step(now)
        return snapshot()
    }

    fun snapshot(): ResourceSnapshot {
        val last = samples.last()
        return ResourceSnapshot(
            platform = platform,
            samples = samples.toList(),
            threads = threads(last.cpuPercent),
            memoryParts = memoryParts(last.memoryBytes),
            memoryHeadroom = headroom(last.memoryBytes),
            diskParts = diskParts(),
            deviceFree = 38_400_000_000,
            charge = ChargeState.Unplugged,
            lowPower = false,
            thermal = if (last.cpuPercent > 60) ThermalLevel.Fair else ThermalLevel.Nominal,
            frames = FrameStats(total = 5_412, slowBuild = 38, slowRaster = 12, worstMs = 94),
            alerts = alerts.sortedByDescending { it.timestamp },
        )
    }

    private fun step(timestamp: Long) {
        val spike = random.nextDouble() < 0.04
        cpu = if (spike) 55.0 + random.nextDouble() * 35.0 else (cpu * 0.7 + (6.0 + random.nextDouble() * 10.0) * 0.3)
        memory += random.nextDouble(-1.5, 2.5) * 1_000_000
        if (memory > 260_000_000 || random.nextDouble() < 0.01) memory -= 45_000_000
        memory = min(max(memory, 140_000_000.0), 300_000_000.0)
        read += (random.nextDouble() * 40_000).toLong() + if (spike) 900_000 else 0
        written += (random.nextDouble() * 12_000).toLong() + if (spike) 300_000 else 0
        battery -= 0.006 + cpu / 10_000
        samples += ResourceSample(timestamp, cpu, memory.toLong(), read, written, battery.roundToInt())
        val limit = (ResourceWindow.FifteenMinutes.millis / interval).toInt() + 1
        if (samples.size > limit) samples.removeAt(0)
    }

    private fun threads(total: Double): List<UsagePart> {
        val names =
            when (platform) {
                ResourcePlatform.Apple -> listOf("main" to 0.42, "1.ui" to 0.18, "1.raster" to 0.12, "com.apple.NSURLConnectionLoader" to 0.1, "Other" to 0.18)
                else -> listOf("main" to 0.38, "1.ui" to 0.16, "RenderThread" to 0.14, "OkHttp Dispatcher" to 0.12, "Other" to 0.2)
            }
        return names.map { (name, weight) -> UsagePart(name, total * weight) }
    }

    private fun memoryParts(total: Long): List<SizePart> {
        val split =
            when (platform) {
                ResourcePlatform.Apple -> listOf("Dirty" to 0.62, "Compressed" to 0.23, "IOKit and graphics" to 0.15)
                else -> listOf("Java heap" to 0.31, "Native heap" to 0.29, "Graphics" to 0.22, "Code" to 0.12, "Other" to 0.06)
            }
        return split.map { (label, share) -> SizePart(label, (total * share).toLong()) }
    }

    private fun headroom(total: Long): SizePart =
        when (platform) {
            ResourcePlatform.Apple -> SizePart("Available before limit", max(0, 2_048_000_000 - total))
            else -> SizePart("Java heap limit", 268_435_456)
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
