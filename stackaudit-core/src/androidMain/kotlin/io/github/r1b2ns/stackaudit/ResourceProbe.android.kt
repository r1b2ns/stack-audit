package io.github.r1b2ns.stackaudit

import android.system.Os
import android.system.OsConstants
import java.io.File

internal class ProcResourceProbe(
    private val proc: File,
    private val ticksPerSecond: Long,
    private val pageSize: Long,
    override val cores: Int,
) : ResourceProbe {
    override fun read(): ProbeReading {
        val cpu = text(File(proc, "stat"))?.let(ProcStat::cpuTicks)?.let { ProcStat.ticksToNanos(it, ticksPerSecond) }
        val memory = text(File(proc, "statm"))?.let(ProcStat::residentPages)?.let { it * pageSize }
        return ProbeReading(cpu, memory, threads())
    }

    private fun threads(): List<ThreadTime> =
        File(proc, "task").listFiles().orEmpty().mapNotNull { dir ->
            val id = dir.name.toLongOrNull() ?: return@mapNotNull null
            val stat = text(File(dir, "stat")) ?: return@mapNotNull null
            val ticks = ProcStat.cpuTicks(stat) ?: return@mapNotNull null
            ThreadTime(id, ProcStat.name(stat).orEmpty(), ProcStat.ticksToNanos(ticks, ticksPerSecond))
        }

    private fun text(file: File): String? = runCatching { file.readText() }.getOrNull()
}

internal actual fun platformResourceProbe(): ResourceProbe? =
    runCatching {
        ProcResourceProbe(
            proc = File("/proc/self"),
            ticksPerSecond = Os.sysconf(OsConstants._SC_CLK_TCK),
            pageSize = Os.sysconf(OsConstants._SC_PAGESIZE),
            cores = Os.sysconf(OsConstants._SC_NPROCESSORS_CONF).toInt().coerceAtLeast(1),
        ).takeIf { File("/proc/self/stat").canRead() }
    }.getOrNull()
