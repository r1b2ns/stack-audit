package io.github.r1b2ns.stackaudit

import android.app.ActivityManager
import android.os.Build

internal actual fun previousExits(): List<ExitRecord> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
    val context = StackAuditAndroid.context ?: return emptyList()
    val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
    return manager.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS).map { info ->
        ExitRecord(
            timestamp = info.timestamp,
            reason = ExitReasons.name(info.reason),
            description = info.description,
            memoryBytes = info.rss.takeIf { it > 0 }?.let { it * 1024 },
        )
    }
}

private const val MAX_EXITS = 10
