package com.dku.pixelvpn

import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

/** Driven only by record-tile.sh on the disposable Android 17 emulator. */
@SdkSuppress(minSdkVersion = 37)
class TileRecording {
    @Test fun verifyShadeTransitions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val host = instrumentation.uiAutomation
        val component = "${instrumentation.targetContext.packageName}/com.dku.pixelvpn.TilePreviewService"
        fun AccessibilityNodeInfo.hasState(state: String): Boolean =
            (isVisibleToUser && contentDescription?.toString() == "VPN preview, $state") ||
                (0 until childCount).any { getChild(it)?.hasState(state) == true }

        fun statusBar(command: String) {
            val fd = host.executeShellCommand("cmd statusbar $command")
            ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
        }

        // The shade emits a window event when opened. An icon change in a compact
        // tile can be silent, so check a fresh accessibility tree after each click.
        fun verify(state: String) {
            host.waitForIdle(1_000, 15_000)
            host.clearCache()
            check(host.rootInActiveWindow?.hasState(state) == true) { "Expected VPN preview, $state" }
        }

        host.executeAndWaitForEvent({ statusBar("expand-settings") }, { event ->
            event.packageName == "com.android.systemui" && host.rootInActiveWindow?.hasState("Off") == true
        }, 30_000)
        verify("Off")
        repeat(2) {
            for (state in listOf("Connecting", "Checking", "Protected", "Off")) {
                statusBar("click-tile $component")
                verify(state)
            }
        }
    }
}
