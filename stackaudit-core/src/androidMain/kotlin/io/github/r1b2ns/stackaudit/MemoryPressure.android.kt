package io.github.r1b2ns.stackaudit

import android.content.ComponentCallbacks2
import android.content.res.Configuration

internal class TrimCallbacks(
    private val onPressure: (PressureSignal) -> Unit,
) : ComponentCallbacks2 {
    override fun onTrimMemory(level: Int) {
        TrimLevels.signal(level)?.let(onPressure)
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        onPressure(PressureSignal(PressureLevel.Critical, "onLowMemory"))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {}
}

internal actual fun watchMemoryPressure(onPressure: (PressureSignal) -> Unit): PressureWatch? {
    val context = StackAuditAndroid.context ?: return null
    val callbacks = TrimCallbacks(onPressure)
    context.registerComponentCallbacks(callbacks)
    return PressureWatch { context.unregisterComponentCallbacks(callbacks) }
}
