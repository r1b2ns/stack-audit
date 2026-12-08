package io.github.r1b2ns.stackaudit

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

public class ResourceMonitoring(
    public val enabled: Boolean = true,
    public val interval: Duration = 2.seconds,
    public val history: Duration = 15.minutes,
    public val pauseInBackground: Boolean = true,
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
)
