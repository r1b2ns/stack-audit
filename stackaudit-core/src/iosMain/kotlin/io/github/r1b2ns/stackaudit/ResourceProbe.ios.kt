package io.github.r1b2ns.stackaudit

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileSystemSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNumber
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.isLowPowerModeEnabled
import platform.Foundation.thermalState
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceBatteryLevelDidChangeNotification
import platform.UIKit.UIDeviceBatteryStateDidChangeNotification
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.concurrent.Volatile
import platform.darwin.KERN_SUCCESS
import platform.darwin.TASK_VM_INFO
import platform.darwin.THREAD_BASIC_INFO
import platform.darwin.integer_tVar
import platform.darwin.mach_msg_type_number_tVar
import platform.darwin.mach_port_deallocate
import platform.darwin.mach_task_self_
import platform.darwin.task_info
import platform.darwin.task_threads
import platform.darwin.task_vm_info_data_t
import platform.darwin.thread_act_array_tVar
import platform.darwin.thread_act_tVar
import platform.darwin.thread_basic_info_data_t
import platform.darwin.thread_info
import platform.darwin.vm_deallocate
import platform.posix.RUSAGE_SELF
import platform.posix.getrusage
import platform.posix.pthread_from_mach_thread_np
import platform.posix.pthread_getname_np
import platform.posix.rusage

@OptIn(ExperimentalForeignApi::class)
internal class MachResourceProbe : ResourceProbe {
    override val cores: Int = NSProcessInfo.processInfo.activeProcessorCount.toInt().coerceAtLeast(1)

    @Volatile
    private var batteryLevel: Int? = null

    @Volatile
    private var charge: ChargeState = ChargeState.Unknown

    @Volatile
    private var enabledBattery = false

    @Volatile
    private var observers: List<Any> = emptyList()

    init {
        dispatch_async(dispatch_get_main_queue()) {
            val device = UIDevice.currentDevice
            if (!device.batteryMonitoringEnabled) {
                device.batteryMonitoringEnabled = true
                enabledBattery = true
            }
            refreshBattery()
            val center = NSNotificationCenter.defaultCenter
            observers =
                listOf(UIDeviceBatteryLevelDidChangeNotification, UIDeviceBatteryStateDidChangeNotification).map { name ->
                    center.addObserverForName(name, null, NSOperationQueue.mainQueue) { _ -> refreshBattery() }
                }
        }
    }

    private fun refreshBattery() {
        val device = UIDevice.currentDevice
        batteryLevel = PowerLevels.appleLevel(device.batteryLevel)
        charge = PowerLevels.appleCharge(device.batteryState.value)
    }

    override fun power(): PowerState {
        val info = NSProcessInfo.processInfo
        return PowerState(batteryLevel, charge, info.isLowPowerModeEnabled(), PowerLevels.appleThermal(info.thermalState.value))
    }

    override fun close() {
        dispatch_async(dispatch_get_main_queue()) {
            observers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
            observers = emptyList()
            if (enabledBattery) {
                UIDevice.currentDevice.batteryMonitoringEnabled = false
                enabledBattery = false
            }
        }
    }

    override fun read(): ProbeReading = ProbeReading(cpuNanos(), footprint(), threads())

    override fun disk(): DiskReading {
        val home = NSHomeDirectory()
        val folders = FOLDERS.map { name -> FolderSize(name, size("$home/$name")) }
        val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(home, null)
        val free = (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue
        val total = (attributes?.get(NSFileSystemSize) as? NSNumber)?.longLongValue
        return DiskReading(folders, free, total)
    }

    private fun size(path: String): Long {
        val enumerator = NSFileManager.defaultManager.enumeratorAtPath(path) ?: return 0
        var total = 0L
        while (enumerator.nextObject() != null) {
            val attributes = enumerator.fileAttributes ?: continue
            if (attributes[NSFileType] != NSFileTypeRegular) continue
            total += (attributes[NSFileSize] as? NSNumber)?.longLongValue ?: 0
        }
        return total
    }

    private fun footprint(): Long? =
        memScoped {
            val info = alloc<task_vm_info_data_t>()
            val count = alloc<mach_msg_type_number_tVar>()
            count.value = (sizeOf<task_vm_info_data_t>() / sizeOf<integer_tVar>()).convert()
            val result = task_info(mach_task_self_, TASK_VM_INFO.convert(), info.ptr.reinterpret(), count.ptr)
            if (result == KERN_SUCCESS) info.phys_footprint.toLong() else null
        }

    private fun cpuNanos(): Long? =
        memScoped {
            val usage = alloc<rusage>()
            if (getrusage(RUSAGE_SELF, usage.ptr) != 0) return@memScoped null
            val seconds = usage.ru_utime.tv_sec + usage.ru_stime.tv_sec
            val micros = usage.ru_utime.tv_usec.toLong() + usage.ru_stime.tv_usec.toLong()
            seconds * 1_000_000_000L + micros * 1_000L
        }

    private fun threads(): List<ThreadTime> =
        memScoped {
            val list = alloc<thread_act_array_tVar>()
            val count = alloc<mach_msg_type_number_tVar>()
            if (task_threads(mach_task_self_, list.ptr, count.ptr) != KERN_SUCCESS) return@memScoped emptyList()
            val threads = list.value ?: return@memScoped emptyList()
            val total = count.value.toInt()
            try {
                (0 until total).mapNotNull { index ->
                    val port = threads[index]
                    val info = alloc<thread_basic_info_data_t>()
                    val infoCount = alloc<mach_msg_type_number_tVar>()
                    infoCount.value = (sizeOf<thread_basic_info_data_t>() / sizeOf<integer_tVar>()).convert()
                    if (thread_info(port, THREAD_BASIC_INFO.convert(), info.ptr.reinterpret(), infoCount.ptr) != KERN_SUCCESS) return@mapNotNull null
                    val nanos =
                        (info.user_time.seconds.toLong() + info.system_time.seconds.toLong()) * 1_000_000_000L +
                            (info.user_time.microseconds.toLong() + info.system_time.microseconds.toLong()) * 1_000L
                    val name = name(port).ifBlank { if (index == 0) "main" else "" }
                    ThreadTime(port.toLong(), name, nanos)
                }
            } finally {
                for (index in 0 until total) mach_port_deallocate(mach_task_self_, threads[index])
                vm_deallocate(mach_task_self_, threads.rawValue.toLong().convert(), (total * sizeOf<thread_act_tVar>()).convert())
            }
        }

    private fun name(port: UInt): String =
        memScoped {
            val thread = pthread_from_mach_thread_np(port) ?: return@memScoped ""
            val buffer = allocArray<ByteVar>(NAME_SIZE)
            if (pthread_getname_np(thread, buffer, NAME_SIZE.convert()) != 0) "" else buffer.toKString()
        }

    private companion object {
        const val NAME_SIZE = 64
        val FOLDERS = listOf("Documents", "Library/Caches", "Library/Application Support", "Library/Preferences", "tmp")
    }
}

internal actual fun platformResourceProbe(): ResourceProbe? = MachResourceProbe()
