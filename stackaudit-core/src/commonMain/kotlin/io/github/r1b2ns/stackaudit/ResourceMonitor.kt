package io.github.r1b2ns.stackaudit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class ThreadTime(
    val id: Long,
    val name: String,
    val cpuNanos: Long,
)

internal class ProbeReading(
    val cpuNanos: Long?,
    val memoryBytes: Long?,
    val threads: List<ThreadTime> = emptyList(),
    val diskReadBytes: Long? = null,
    val diskWriteBytes: Long? = null,
)

internal class DiskReading(
    val folders: List<FolderSize>,
    val freeBytes: Long?,
    val totalBytes: Long?,
)

internal interface ResourceProbe {
    val cores: Int

    fun read(): ProbeReading

    fun disk(): DiskReading? = null

    fun power(): PowerState? = null

    fun close() {}
}

internal object PowerLevels {
    fun androidCharge(status: Int): ChargeState =
        when (status) {
            2 -> ChargeState.Charging
            5 -> ChargeState.Full
            3, 4 -> ChargeState.Unplugged
            else -> ChargeState.Unknown
        }

    fun androidThermal(status: Int?): ThermalState =
        when {
            status == null -> ThermalState.Unknown
            status <= 0 -> ThermalState.Nominal
            status == 1 -> ThermalState.Fair
            status == 2 -> ThermalState.Serious
            else -> ThermalState.Critical
        }

    fun appleCharge(state: Long): ChargeState =
        when (state) {
            1L -> ChargeState.Unplugged
            2L -> ChargeState.Charging
            3L -> ChargeState.Full
            else -> ChargeState.Unknown
        }

    fun appleThermal(state: Long): ThermalState =
        when (state) {
            0L -> ThermalState.Nominal
            1L -> ThermalState.Fair
            2L -> ThermalState.Serious
            3L -> ThermalState.Critical
            else -> ThermalState.Unknown
        }

    fun percent(
        level: Int,
        scale: Int,
    ): Int? = if (level < 0 || scale <= 0) null else (level * 100 / scale).coerceIn(0, 100)

    fun appleLevel(level: Float): Int? = if (level < 0f) null else (level * 100).toInt().coerceIn(0, 100)
}

internal expect fun platformResourceProbe(): ResourceProbe?

internal class ResourceMonitor(
    private val probe: ResourceProbe,
    private val settings: ResourceMonitoring,
    private val onThermalChange: (from: ThermalState, to: ThermalState) -> Unit = { _, _ -> },
    private val now: () -> Long,
) {
    private var power: PowerState? = null
    private var powerAt: Long? = null

    private val state = MutableStateFlow<List<ResourceSample>>(emptyList())
    private val diskState = MutableStateFlow<DiskUsage?>(null)
    private var diskAt: Long? = null
    private val capacity = (settings.history / settings.interval).toInt().coerceAtLeast(1) + 1
    private var previous: ProbeReading? = null
    private var previousAt = 0L

    val samples: StateFlow<List<ResourceSample>> = state.asStateFlow()

    val disk: StateFlow<DiskUsage?> = diskState.asStateFlow()

    fun measureDisk(): DiskUsage? {
        val reading = probe.disk() ?: return null
        val at = now()
        diskAt = at
        return DiskUsage(at, reading.folders, reading.freeBytes, reading.totalBytes).also { diskState.value = it }
    }

    private fun readPower(at: Long): PowerState? {
        val last = powerAt
        if (last != null && at - last < POWER_INTERVAL_MS) return power
        val fresh = runCatching { probe.power() }.getOrNull() ?: return power
        val before = power?.thermal
        power = fresh
        powerAt = at
        if (before != null && before != fresh.thermal) onThermalChange(before, fresh.thermal)
        return fresh
    }

    private fun diskDue(): Boolean {
        val last = diskAt ?: return true
        return now() - last >= settings.diskInterval.inWholeMilliseconds
    }

    fun sample(): ResourceSample {
        val reading = probe.read()
        val at = now()
        val last = previous
        val elapsed = at - previousAt
        val cores = probe.cores.coerceAtLeast(1)
        val cpu =
            if (last == null || elapsed <= 0) {
                null
            } else {
                val before = last.cpuNanos
                val after = reading.cpuNanos
                if (before == null || after == null) null else cpuPercent(after - before, elapsed, cores)
            }
        val threads = if (last == null || elapsed <= 0) emptyList() else threadUsage(last.threads, reading.threads, elapsed, cores)
        previous = reading
        previousAt = at
        val sample = ResourceSample(at, cpu, reading.memoryBytes, threads, reading.diskReadBytes, reading.diskWriteBytes, readPower(at))
        state.value = (state.value + sample).takeLast(capacity)
        return sample
    }

    fun start(
        scope: CoroutineScope,
        active: StateFlow<Boolean> = MutableStateFlow(true),
    ): Job =
        scope.launch {
            while (isActive) {
                if (!active.value) {
                    active.first { it }
                    previous = null
                }
                try {
                    sample()
                    if (diskDue()) measureDisk()
                } catch (error: Throwable) {
                    platformLog("StackAudit: resource sample failed: ${error.message}")
                }
                delay(settings.interval)
            }
        }

    companion object {
        const val POWER_INTERVAL_MS = 10_000L
        const val TOP_THREADS = 5
        const val OTHER_THREADS = "Other"

        fun cpuPercent(
            deltaNanos: Long,
            elapsedMs: Long,
            cores: Int,
        ): Double {
            if (elapsedMs <= 0 || deltaNanos <= 0) return 0.0
            val available = elapsedMs.toDouble() * 1_000_000.0 * cores.coerceAtLeast(1)
            return (deltaNanos / available * 100.0).coerceIn(0.0, 100.0)
        }

        fun threadUsage(
            before: List<ThreadTime>,
            after: List<ThreadTime>,
            elapsedMs: Long,
            cores: Int,
        ): List<ThreadUsage> {
            val earlier = before.associateBy { it.id }
            val busy =
                after.mapNotNull { thread ->
                    val start = earlier[thread.id]?.cpuNanos ?: return@mapNotNull null
                    val percent = cpuPercent(thread.cpuNanos - start, elapsedMs, cores)
                    if (percent > 0.0) ThreadUsage(thread.name, percent) else null
                }
            val (unnamed, named) = busy.partition { it.name.isBlank() }
            val ranked = named.sortedByDescending { it.cpuPercent }
            val top = if (ranked.size <= TOP_THREADS + 1 && unnamed.isEmpty()) ranked else ranked.take(TOP_THREADS)
            val rest = ranked.drop(top.size).sumOf { it.cpuPercent } + unnamed.sumOf { it.cpuPercent }
            return if (rest > 0.0) top + ThreadUsage(OTHER_THREADS, rest) else top
        }
    }
}

internal object ProcStat {
    fun name(stat: String): String? {
        val open = stat.indexOf('(')
        val close = stat.lastIndexOf(')')
        if (open < 0 || close <= open) return null
        return stat.substring(open + 1, close)
    }

    fun cpuTicks(stat: String): Long? {
        val close = stat.lastIndexOf(')')
        if (close < 0) return null
        val fields = stat.substring(close + 1).trim().split(' ').filter { it.isNotEmpty() }
        val user = fields.getOrNull(UTIME)?.toLongOrNull() ?: return null
        val system = fields.getOrNull(STIME)?.toLongOrNull() ?: return null
        return user + system
    }

    fun io(text: String): Pair<Long, Long>? {
        val values =
            text.lineSequence().mapNotNull { line ->
                val key = line.substringBefore(':').trim()
                val value = line.substringAfter(':', "").trim().toLongOrNull() ?: return@mapNotNull null
                key to value
            }.toMap()
        val read = values["read_bytes"] ?: return null
        val written = values["write_bytes"] ?: return null
        return read to written
    }

    fun residentPages(statm: String): Long? =
        statm.trim().split(' ').filter { it.isNotEmpty() }.getOrNull(1)?.toLongOrNull()

    fun ticksToNanos(
        ticks: Long,
        ticksPerSecond: Long,
    ): Long = if (ticksPerSecond <= 0) 0 else ticks * (1_000_000_000L / ticksPerSecond)

    private const val UTIME = 11
    private const val STIME = 12
}
