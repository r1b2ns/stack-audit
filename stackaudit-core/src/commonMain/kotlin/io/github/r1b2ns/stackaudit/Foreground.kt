package io.github.r1b2ns.stackaudit

internal class ForegroundState(
    val foreground: Boolean,
    val watch: Watch,
)

internal expect fun watchForeground(onChange: (Boolean) -> Unit): ForegroundState?

internal class ForegroundTracker(
    initial: Boolean,
) {
    private val started = mutableSetOf<Any>()
    private var startedBeforeWatching = initial

    val foreground: Boolean get() = started.isNotEmpty() || startedBeforeWatching

    fun started(key: Any): Boolean {
        started += key
        return foreground
    }

    fun stopped(key: Any): Boolean {
        if (!started.remove(key)) startedBeforeWatching = false
        return foreground
    }
}
