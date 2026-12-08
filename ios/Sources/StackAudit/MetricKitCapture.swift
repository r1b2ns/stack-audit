import Foundation
import MetricKit
import StackAuditKit

struct MetricExit: Equatable {
    let timestamp: Date
    let reason: String
    let description: String?
    let memoryBytes: Int64
}

final class MetricKitCapture: NSObject, MXMetricManagerSubscriber {
    static let shared = MetricKitCapture()
    private var installed = false
    var sink: (MetricExit) -> Void = { exit in
        StackAuditBridge.shared.recordPreviousExit(
            timestamp: Int64(exit.timestamp.timeIntervalSince1970 * 1000),
            reason: exit.reason,
            description: exit.description,
            memoryBytes: exit.memoryBytes
        )
    }

    static func enable() {
        guard !shared.installed else { return }
        shared.installed = true
        MXMetricManager.shared.add(shared)
    }

    func didReceive(_ payloads: [MXMetricPayload]) {
        for payload in payloads {
            let peak = payload.memoryMetrics.map { Int64($0.peakMemoryUsage.converted(to: .bytes).value) } ?? 0
            let foreground = payload.applicationExitMetrics.map { Self.foregroundCounts($0.foregroundExitData) } ?? [:]
            let background = payload.applicationExitMetrics.map { Self.backgroundCounts($0.backgroundExitData) } ?? [:]
            Self.exits(at: payload.timeStampEnd, foreground: foreground, background: background, peakMemory: peak).forEach(sink)
        }
    }

    func didReceive(_ payloads: [MXDiagnosticPayload]) {
        for payload in payloads {
            let at = payload.timeStampEnd
            payload.crashDiagnostics?.forEach { crash in
                sink(MetricExit(timestamp: at, reason: "CRASH", description: Self.crashDescription(type: crash.exceptionType?.intValue, signal: crash.signal?.intValue, reason: crash.terminationReason), memoryBytes: 0))
            }
            payload.hangDiagnostics?.forEach { hang in
                sink(MetricExit(timestamp: at, reason: "HANG", description: "Main thread hung for \(Self.seconds(hang.hangDuration))", memoryBytes: 0))
            }
            payload.cpuExceptionDiagnostics?.forEach { cpu in
                sink(MetricExit(timestamp: at, reason: "CPU_EXCEPTION", description: "\(Self.seconds(cpu.totalCPUTime)) of CPU over \(Self.seconds(cpu.totalSampledTime))", memoryBytes: 0))
            }
            payload.diskWriteExceptionDiagnostics?.forEach { disk in
                let bytes = Int64(disk.totalWritesCaused.converted(to: .bytes).value)
                sink(MetricExit(timestamp: at, reason: "DISK_WRITE_EXCEPTION", description: "\(ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)) written", memoryBytes: 0))
            }
        }
    }

    static func exits(at timestamp: Date, foreground: [String: Int], background: [String: Int], peakMemory: Int64) -> [MetricExit] {
        let sides = [("in the foreground", foreground), ("in the background", background)]
        return sides.flatMap { side, counts in
            counts.filter { $0.value > 0 }.sorted { $0.key < $1.key }.map { reason, count in
                MetricExit(timestamp: timestamp, reason: reason, description: "\(count) \(count == 1 ? "time" : "times") \(side) in the last MetricKit report", memoryBytes: reason == "MEMORY_LIMIT" ? peakMemory : 0)
            }
        }
    }

    static func crashDescription(type: Int?, signal: Int?, reason: String?) -> String {
        [type.map { "exception type \($0)" }, signal.map { "signal \($0)" }, reason].compactMap { $0 }.joined(separator: ", ")
    }

    static func foregroundCounts(_ data: MXForegroundExitData) -> [String: Int] {
        [
            "MEMORY_LIMIT": data.cumulativeMemoryResourceLimitExitCount,
            "WATCHDOG": data.cumulativeAppWatchdogExitCount,
            "BAD_ACCESS": data.cumulativeBadAccessExitCount,
            "ILLEGAL_INSTRUCTION": data.cumulativeIllegalInstructionExitCount,
            "ABNORMAL": data.cumulativeAbnormalExitCount,
        ]
    }

    static func backgroundCounts(_ data: MXBackgroundExitData) -> [String: Int] {
        [
            "MEMORY_LIMIT": data.cumulativeMemoryResourceLimitExitCount,
            "MEMORY_PRESSURE": data.cumulativeMemoryPressureExitCount,
            "CPU_LIMIT": data.cumulativeCPUResourceLimitExitCount,
            "WATCHDOG": data.cumulativeAppWatchdogExitCount,
            "BACKGROUND_TASK_TIMEOUT": data.cumulativeBackgroundTaskAssertionTimeoutExitCount,
            "SUSPENDED_WITH_LOCKED_FILE": data.cumulativeSuspendedWithLockedFileExitCount,
            "BAD_ACCESS": data.cumulativeBadAccessExitCount,
            "ABNORMAL": data.cumulativeAbnormalExitCount,
        ]
    }

    private static func seconds(_ measurement: Measurement<UnitDuration>) -> String {
        String(format: "%.1f s", measurement.converted(to: .seconds).value)
    }
}
