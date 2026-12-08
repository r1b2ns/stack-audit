package io.github.r1b2ns.stackaudit

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import java.io.File

internal class ProcResourceProbe(
    private val proc: File,
    private val ticksPerSecond: Long,
    private val pageSize: Long,
    override val cores: Int,
    private val folders: List<Pair<String, File>> = emptyList(),
    private val space: () -> Pair<Long, Long>? = { null },
    private val powerState: () -> PowerState? = { null },
) : ResourceProbe {
    override fun power(): PowerState? = powerState()

    override fun read(): ProbeReading {
        val cpu = text(File(proc, "stat"))?.let(ProcStat::cpuTicks)?.let { ProcStat.ticksToNanos(it, ticksPerSecond) }
        val memory = text(File(proc, "statm"))?.let(ProcStat::residentPages)?.let { it * pageSize }
        val io = text(File(proc, "io"))?.let(ProcStat::io)
        return ProbeReading(cpu, memory, threads(), io?.first, io?.second)
    }

    override fun disk(): DiskReading {
        val sizes = folders.map { (name, dir) -> FolderSize(name, size(dir)) }
        val (free, total) = runCatching { space() }.getOrNull() ?: (null to null)
        return DiskReading(sizes, free, total)
    }

    private fun threads(): List<ThreadTime> =
        File(proc, "task").listFiles().orEmpty().mapNotNull { dir ->
            val id = dir.name.toLongOrNull() ?: return@mapNotNull null
            val stat = text(File(dir, "stat")) ?: return@mapNotNull null
            val ticks = ProcStat.cpuTicks(stat) ?: return@mapNotNull null
            ThreadTime(id, ProcStat.name(stat).orEmpty(), ProcStat.ticksToNanos(ticks, ticksPerSecond))
        }

    private fun text(file: File): String? = runCatching { file.readText() }.getOrNull()

    companion object {
        fun size(root: File): Long {
            if (!root.exists()) return 0
            val seen = HashSet<String>()
            return root
                .walkTopDown()
                .onEnter { dir -> runCatching { seen.add(dir.canonicalPath) }.getOrDefault(false) }
                .filter { it.isFile }
                .sumOf { it.length() }
        }
    }
}

internal actual fun platformResourceProbe(): ResourceProbe? =
    runCatching {
        val context = StackAuditAndroid.context
        val folders =
            if (context == null) {
                emptyList()
            } else {
                val data = context.filesDir.parentFile ?: context.filesDir
                listOf(
                    "files" to context.filesDir,
                    "cache" to context.cacheDir,
                    "databases" to File(data, "databases"),
                    "shared_prefs" to File(data, "shared_prefs"),
                    "no_backup" to context.noBackupFilesDir,
                    "code_cache" to context.codeCacheDir,
                )
            }
        ProcResourceProbe(
            proc = File("/proc/self"),
            ticksPerSecond = Os.sysconf(OsConstants._SC_CLK_TCK),
            pageSize = Os.sysconf(OsConstants._SC_PAGESIZE),
            cores = Os.sysconf(OsConstants._SC_NPROCESSORS_CONF).toInt().coerceAtLeast(1),
            folders = folders,
            space = {
                val dir = context?.filesDir ?: return@ProcResourceProbe null
                val stat = StatFs(dir.absolutePath)
                stat.availableBytes to stat.totalBytes
            },
            powerState = { context?.let(::androidPower) },
        ).takeIf { File("/proc/self/stat").canRead() }
    }.getOrNull()

internal fun androidPower(context: Context): PowerState? {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val level = PowerLevels.percent(battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1))
    val charge = PowerLevels.androidCharge(battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1))
    val manager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val thermal = if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) manager.currentThermalStatus else null
    return PowerState(level, charge, manager?.isPowerSaveMode == true, PowerLevels.androidThermal(thermal))
}
