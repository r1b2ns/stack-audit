package io.github.r1b2ns.stackaudit

internal class PressureSignal(
    val level: PressureLevel,
    val signal: String,
)

internal fun interface Watch {
    fun stop()
}

internal expect fun watchMemoryPressure(onPressure: (PressureSignal) -> Unit): Watch?

internal object TrimLevels {
    fun signal(level: Int): PressureSignal? =
        when (level) {
            RUNNING_MODERATE -> PressureSignal(PressureLevel.Moderate, "onTrimMemory(RUNNING_MODERATE)")
            RUNNING_LOW -> PressureSignal(PressureLevel.Low, "onTrimMemory(RUNNING_LOW)")
            RUNNING_CRITICAL -> PressureSignal(PressureLevel.Critical, "onTrimMemory(RUNNING_CRITICAL)")
            BACKGROUND -> PressureSignal(PressureLevel.Moderate, "onTrimMemory(BACKGROUND)")
            MODERATE -> PressureSignal(PressureLevel.Low, "onTrimMemory(MODERATE)")
            COMPLETE -> PressureSignal(PressureLevel.Critical, "onTrimMemory(COMPLETE)")
            else -> null
        }

    const val RUNNING_MODERATE = 5
    const val RUNNING_LOW = 10
    const val RUNNING_CRITICAL = 15
    const val UI_HIDDEN = 20
    const val BACKGROUND = 40
    const val MODERATE = 60
    const val COMPLETE = 80
}

internal object ResourceTitles {
    fun title(payload: ResourcePayload): String {
        val memory = payload.memoryBytes?.let { " at ${megabytes(it)}" }.orEmpty()
        return when (payload.kind) {
            ResourceEventKind.MemoryPressure -> "Memory pressure (${payload.level?.name?.lowercase() ?: "unknown"})$memory"
            ResourceEventKind.ThermalChanged -> {
                val from = payload.previousThermal?.let { " from ${it.name.lowercase()}" }.orEmpty()
                "Thermal state ${(payload.thermal ?: ThermalState.Unknown).name.lowercase()}$from"
            }
        }
    }

    fun megabytes(bytes: Long): String {
        val tenths = (bytes + 50_000) / 100_000
        val whole = tenths / 10
        val fraction = tenths % 10
        return if (fraction == 0L) "$whole MB" else "$whole.$fraction MB"
    }
}
