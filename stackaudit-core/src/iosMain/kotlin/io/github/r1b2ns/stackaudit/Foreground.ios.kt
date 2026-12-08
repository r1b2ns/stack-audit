package io.github.r1b2ns.stackaudit

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSThread
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification

internal actual fun watchForeground(onChange: (Boolean) -> Unit): ForegroundState? {
    val center = NSNotificationCenter.defaultCenter
    val background = center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { _ -> onChange(false) }
    val foreground = center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ -> onChange(true) }
    val initial =
        if (NSThread.isMainThread) {
            UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateBackground
        } else {
            true
        }
    return ForegroundState(
        initial,
        Watch {
            center.removeObserver(background)
            center.removeObserver(foreground)
        },
    )
}
