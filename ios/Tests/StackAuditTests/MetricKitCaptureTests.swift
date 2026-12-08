import XCTest
@testable import StackAudit

final class MetricKitCaptureTests: XCTestCase {
    func testTurnsExitCountsIntoRecords() {
        let at = Date(timeIntervalSince1970: 1_700_000_000)
        let exits = MetricKitCapture.exits(
            at: at,
            foreground: ["MEMORY_LIMIT": 1, "WATCHDOG": 0],
            background: ["CPU_LIMIT": 3, "MEMORY_PRESSURE": 0],
            peakMemory: 300_000_000
        )
        XCTAssertEqual(exits, [
            MetricExit(timestamp: at, reason: "MEMORY_LIMIT", description: "1 time in the foreground in the last MetricKit report", memoryBytes: 300_000_000),
            MetricExit(timestamp: at, reason: "CPU_LIMIT", description: "3 times in the background in the last MetricKit report", memoryBytes: 0),
        ])
    }

    func testDescribesCrashes() {
        XCTAssertEqual(MetricKitCapture.crashDescription(type: 1, signal: 11, reason: "Namespace SIGNAL"), "exception type 1, signal 11, Namespace SIGNAL")
        XCTAssertEqual(MetricKitCapture.crashDescription(type: nil, signal: nil, reason: nil), "")
    }

    func testEnableIsIdempotent() {
        MetricKitCapture.enable()
        MetricKitCapture.enable()
    }
}
