package com.dku.pixelvpn

import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Test

/** Driven only by record-tile.sh on the disposable Android 17 emulator. */
@SdkSuppress(minSdkVersion = 37)
class TileRecording {
    @Test fun verifyShadeTransitions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val component = "${instrumentation.targetContext.packageName}/com.dku.pixelvpn.TilePreviewService"

        fun expect(command: String, state: String) {
            device.executeShellCommand("cmd statusbar $command")
            val tile = By.desc("VPN preview, $state").pkg("com.android.systemui")
            check(device.wait(Until.hasObject(tile), 30_000) == true) { "Expected VPN preview, $state" }
            instrumentation.uiAutomation.waitForIdle(1_000, 15_000)
            check(device.hasObject(tile)) { "VPN preview did not settle on $state" }
        }

        expect("expand-settings", "Off")
        repeat(2) {
            for (state in listOf("Connecting", "Checking", "Protected", "Off")) {
                expect("click-tile $component", state)
            }
        }
    }
}
