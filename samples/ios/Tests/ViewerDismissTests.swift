import StackAudit
import StackAuditKit
import UIKit
import XCTest

@MainActor
final class ViewerDismissTests: XCTestCase {
    private var window: UIWindow!

    override func setUp() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        window = try XCTUnwrap(scene.windows.first { $0.isKeyWindow } ?? scene.windows.first)
        try await closeEverything()
    }

    override func tearDown() async throws {
        try await closeEverything()
        window = nil
    }

    func testQuickSecondShakeKeepsTheModalUnderTheViewer() async throws {
        let modal = UIViewController()
        root.present(modal, animated: false)
        try await waitForPresented(1)
        shake()
        try await waitForPresented(2)

        shake()
        shake()
        try await waitUntil("the viewer closes") { !StackAuditUi.shared.isOpen }
        try await Task.sleep(nanoseconds: 1_500_000_000)

        XCTAssertEqual(presentedControllers, [modal])
    }

    func testShakeWithASheetOverTheViewerClosesBoth() async throws {
        shake()
        try await waitForPresented(1)
        presentedControllers[0].present(UIViewController(), animated: true)
        try await waitForPresented(2)

        shake()
        try await waitForPresented(0)
        XCTAssertFalse(StackAuditUi.shared.isOpen)

        shake()
        try await waitForPresented(1)
        XCTAssertTrue(StackAuditUi.shared.isOpen)
    }

    private var root: UIViewController { window.rootViewController! }

    private var presentedControllers: [UIViewController] {
        var controllers: [UIViewController] = []
        var top = root.presentedViewController
        while let current = top {
            controllers.append(current)
            top = current.presentedViewController
        }
        return controllers
    }

    private func shake() {
        window.motionEnded(.motionShake, with: nil)
    }

    private func closeEverything() async throws {
        if root.presentedViewController != nil {
            root.dismiss(animated: false)
        }
        try await waitForPresented(0)
    }

    private func waitForPresented(_ count: Int) async throws {
        try await waitUntil("\(count) presented controllers") {
            let controllers = self.presentedControllers
            return controllers.count == count && !controllers.contains { $0.isBeingPresented || $0.isBeingDismissed }
        }
    }

    private func waitUntil(_ description: String, _ condition: () -> Bool) async throws {
        for _ in 0..<200 {
            if condition() { return }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTFail("Timed out waiting for \(description)")
    }
}
