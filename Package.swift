// swift-tools-version:5.9
import Foundation
import PackageDescription

let releaseVersion = "0.4.2"
let releaseChecksum = "2f4bc7d4ec027087f718dc40082804f81c6e0f7314494565db92d23e013df9fe"

let packageRoot = URL(fileURLWithPath: #filePath).deletingLastPathComponent().path
let localKit = "stackaudit-apple/build/XCFrameworks/debug/StackAuditKit.xcframework"
let useLocalKit = releaseChecksum.isEmpty || FileManager.default.fileExists(atPath: "\(packageRoot)/\(localKit)")

let kit: Target =
    useLocalKit
        ? .binaryTarget(name: "StackAuditKit", path: localKit)
        : .binaryTarget(
            name: "StackAuditKit",
            url: "https://github.com/r1b2ns/stack-audit/releases/download/v\(releaseVersion)/StackAuditKit.xcframework.zip",
            checksum: releaseChecksum
        )

let package = Package(
    name: "StackAudit",
    platforms: [.iOS(.v15)],
    products: [
        .library(name: "StackAudit", targets: ["StackAudit"]),
    ],
    targets: [
        kit,
        .target(
            name: "StackAudit",
            dependencies: ["StackAuditKit"],
            path: "ios/Sources/StackAudit",
            linkerSettings: [.linkedLibrary("sqlite3")]
        ),
        .testTarget(
            name: "StackAuditTests",
            dependencies: ["StackAudit"],
            path: "ios/Tests/StackAuditTests"
        ),
    ]
)
