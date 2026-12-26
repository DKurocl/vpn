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

        fun expect(command: String, state: String) {
            host.executeAndWaitForEvent({
                val fd = host.executeShellCommand("cmd statusbar $command")
                ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
            }, { event ->
                event.packageName == "com.android.systemui" && host.rootInActiveWindow?.hasState(state) == true
            }, 30_000)
            host.waitForIdle(1_000, 15_000)
            check(host.rootInActiveWindow?.hasState(state) == true) { "Expected $state after $command" }
        }

        expect("expand-settings", "Off")
        repeat(2) {
            for (state in listOf("Connecting", "Checking", "Protected", "Off")) {
                expect("click-tile $component", state)
            }
        }
    }
}
