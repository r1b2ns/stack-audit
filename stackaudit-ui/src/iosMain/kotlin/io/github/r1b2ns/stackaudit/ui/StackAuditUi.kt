package io.github.r1b2ns.stackaudit.ui

import androidx.compose.ui.window.ComposeUIViewController
import io.github.r1b2ns.stackaudit.StackAudit
import platform.UIKit.UIApplication
import platform.UIKit.UIImage
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UITabBarAppearance
import platform.UIKit.UITabBarController
import platform.UIKit.UITabBarItem
import platform.UIKit.tabBarItem
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow

public object StackAuditUi {
    private var installed = false
    private var presented: UIViewController? = null

    public val isOpen: Boolean
        get() {
            val controller = presented ?: return false
            if (controller.presentingViewController == null && !controller.isBeingPresented() && !controller.isBeingDismissed()) {
                presented = null
                return false
            }
            return true
        }

    public fun install() {
        if (installed) return
        installed = true
        StackAudit.registerViewer { present() }
    }

    public fun viewController(onClose: () -> Unit = {}): UIViewController {
        StarPromptCenter.record(StarTrigger.ViewerOpen, Tab.Requests)
        val tabs = UITabBarController()
        tabs.tabBar.scrollEdgeAppearance = UITabBarAppearance().apply { configureWithDefaultBackground() }
        val select: (Tab) -> Unit = { tabs.selectedIndex = it.ordinal.toULong() }
        tabs.setViewControllers(
            Tab.entries.map { tab ->
                ComposeUIViewController(configure = { enforceStrictPlistSanityCheck = false }) { AuditRoot(onClose, tab, select) }.apply {
                    tabBarItem = UITabBarItem(title = tab.title, image = UIImage.systemImageNamed(tab.symbol), selectedImage = UIImage.systemImageNamed(tab.selectedSymbol))
                }
            },
            animated = false,
        )
        return tabs
    }

    private val Tab.symbol: String
        get() =
            when (this) {
                Tab.Requests -> "list.bullet"
                Tab.Storage -> "internaldrive"
                Tab.Flags -> "flag"
                Tab.Monitor -> "speedometer"
                Tab.Settings -> "gearshape"
            }

    private val Tab.selectedSymbol: String
        get() =
            when (this) {
                Tab.Requests -> "list.bullet"
                Tab.Storage -> "internaldrive.fill"
                Tab.Flags -> "flag.fill"
                Tab.Monitor -> "speedometer"
                Tab.Settings -> "gearshape.fill"
            }

    public fun present() {
        if (isOpen) return
        val top = topViewController() ?: return
        val controller = viewController { dismiss() }
        controller.modalPresentationStyle = UIModalPresentationFullScreen
        presented = controller
        top.presentViewController(controller, animated = true, completion = null)
    }

    public fun dismiss() {
        val controller = presented ?: return
        if (controller.isBeingDismissed()) return
        val presenter = controller.presentingViewController ?: return
        presenter.dismissViewControllerAnimated(true) {
            if (presented === controller) presented = null
        }
    }

    internal fun topViewController(): UIViewController? {
        val window =
            UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>().firstOrNull { it.isKeyWindow() }
                ?: UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>().firstOrNull()
        var top = window?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        return top
    }
}
