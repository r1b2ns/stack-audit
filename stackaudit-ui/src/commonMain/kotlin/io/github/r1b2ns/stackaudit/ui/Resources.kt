package io.github.r1b2ns.stackaudit.ui

import io.github.r1b2ns.stackaudit.ChargeState
import io.github.r1b2ns.stackaudit.ResourceSample
import io.github.r1b2ns.stackaudit.ThermalState
import io.github.r1b2ns.stackaudit.ThreadUsage
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal enum class ResourcePlatform { Android, Apple, Jvm }

internal expect val resourcePlatform: ResourcePlatform

internal enum class ResourceWindow(val title: String, val millis: Long) {
    OneMinute("1 min", 60_000),
    FiveMinutes("5 min", 300_000),
    FifteenMinutes("15 min", 900_000),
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
        samples: List<ResourceSample>,
        bytes: (ResourceSample) -> Long?,
    ): Long? {
        val known = samples.filter { bytes(it) != null }
        if (known.size < 2) return null
        val first = known.first()
        val last = known.last()
        val elapsed = last.timestamp - first.timestamp
        if (elapsed <= 0) return null
        val delta = max(0, (bytes(last) ?: 0) - (bytes(first) ?: 0))
        return (delta * 1000.0 / elapsed).roundToLong()
    }

    fun perSecond(bytes: Long?): String = if (bytes == null) "–" else "${Presentation.bytes(bytes)}/s"

    fun batteryValues(samples: List<ResourceSample>): List<Double> = samples.mapNotNull { it.power?.batteryLevel?.toDouble() }

    fun batteryDrop(samples: List<ResourceSample>): Int? {
        val levels = samples.mapNotNull { it.power?.batteryLevel }
        if (levels.size < 2) return null
        return max(0, levels.first() - levels.last())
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

    fun pressureTone(title: String): Tone =
        when {
            "(critical)" in title || "critical" in title -> Tone.Red
            "(low)" in title || "serious" in title || title.startsWith("Previous run ended") -> Tone.Orange
            else -> Tone.Blue
        }

    fun thermalTone(state: ThermalState): Tone =
        when (state) {
            ThermalState.Nominal -> Tone.Green
            ThermalState.Fair -> Tone.Orange
            ThermalState.Serious, ThermalState.Critical -> Tone.Red
            ThermalState.Unknown -> Tone.Gray
        }

    fun title(state: ThermalState): String = state.name

    fun title(state: ChargeState): String =
        when (state) {
            ChargeState.Charging -> "Charging"
            ChargeState.Full -> "Full"
            ChargeState.Unplugged -> "Unplugged"
            ChargeState.Unknown -> "Unknown"
        }

    fun memory(bytes: Long?): String = if (bytes == null) "–" else Presentation.bytes(bytes)
}
