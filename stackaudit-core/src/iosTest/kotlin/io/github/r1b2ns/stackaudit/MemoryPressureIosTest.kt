package io.github.r1b2ns.stackaudit

import platform.Foundation.NSDate
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSRunLoop
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class MemoryPressureIosTest {
    private fun post() {
        NSNotificationCenter.defaultCenter.postNotificationName(UIApplicationDidReceiveMemoryWarningNotification, null)
        NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.2))
    }

    @Test
    fun memoryWarningIsReportedUntilStopped() {
        val received = mutableListOf<PressureSignal>()
        val watch = assertNotNull(watchMemoryPressure { received += it })
        post()
        assertEquals(1, received.size)
        assertEquals(PressureLevel.Critical, received.single().level)
        assertEquals(MEMORY_WARNING_SIGNAL, received.single().signal)
        watch.stop()
        post()
        assertEquals(1, received.size)
    }
}
