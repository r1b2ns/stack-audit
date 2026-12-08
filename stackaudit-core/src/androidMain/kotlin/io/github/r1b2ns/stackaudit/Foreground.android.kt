package io.github.r1b2ns.stackaudit

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Bundle

internal class ForegroundCallbacks(
    initial: Boolean,
    private val onChange: (Boolean) -> Unit,
) : Application.ActivityLifecycleCallbacks {
    private val tracker = ForegroundTracker(initial)
    private var last = initial

    private fun publish(foreground: Boolean) {
        if (foreground == last) return
        last = foreground
        onChange(foreground)
    }

    override fun onActivityStarted(activity: Activity) = publish(tracker.started(activity))

    override fun onActivityStopped(activity: Activity) = publish(tracker.stopped(activity))

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) {}

    override fun onActivityResumed(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) {}

    override fun onActivityDestroyed(activity: Activity) {}
}

internal fun isProcessVisible(): Boolean {
    val info = ActivityManager.RunningAppProcessInfo()
    ActivityManager.getMyMemoryState(info)
    return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
}

internal actual fun watchForeground(onChange: (Boolean) -> Unit): ForegroundState? {
    val application = StackAuditAndroid.context as? Application ?: return null
    val initial = runCatching { isProcessVisible() }.getOrDefault(true)
    val callbacks = ForegroundCallbacks(initial, onChange)
    application.registerActivityLifecycleCallbacks(callbacks)
    return ForegroundState(initial, Watch { application.unregisterActivityLifecycleCallbacks(callbacks) })
}
