package io.github.r1b2ns.stackaudit

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification

internal const val MEMORY_WARNING_SIGNAL = "didReceiveMemoryWarning"

internal actual fun watchMemoryPressure(onPressure: (PressureSignal) -> Unit): Watch? {
    val center = NSNotificationCenter.defaultCenter
    val observer =
        center.addObserverForName(UIApplicationDidReceiveMemoryWarningNotification, null, NSOperationQueue.mainQueue) { _ ->
            onPressure(PressureSignal(PressureLevel.Critical, MEMORY_WARNING_SIGNAL))
        }
    return Watch { center.removeObserver(observer) }
}
