package ua.olex.family

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Sample the actual Compose popup/dialog root. System window alpha is external to this capture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h600dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WindowFilmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun record(name: String) {
        var visible by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme(dark = true) {
                Box(Modifier.fillMaxSize().background(Surfaces.page)) {
                    Box(Modifier.align(Alignment.TopEnd)) {
                        FamilyButton("Actions", { visible = true })
                        if (name == "menu") FamilyMenu(visible, { visible = false },
                            listOf("View history", "Rename", "Archive", "Settings", "Help")) {}
                    }
                    if (visible && name == "dialog") FamilyDialog("Connection", { visible = false },
                        { FamilyButton("Save", { visible = false }) }, { FamilyButton("Cancel", { visible = false }) }) {
                        Text("Use the selected connection mode.")
                    }
                    if (visible && name == "editor") FamilyEditorSheet({ visible = false }) {
                        Column(Modifier.fillMaxWidth().height(320.dp).padding(24.dp)) { Text("Edit timer") }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(800)
        val out = File("build/reports/window-films", name).apply { mkdirs() }
        val origin = compose.mainClock.currentTime
        val matcher = if (name == "menu") isPopup() else isDialog()
        val frames = JSONArray()
        fun capture() {
            val ms = compose.mainClock.currentTime - origin
            val match = compose.onAllNodes(matcher, useUnmergedTree = true)
            val count = match.fetchSemanticsNodes().size
            check(count <= 1)
            val row = JSONObject().put("t_ms", ms).put("window", count == 1)
            if (count == 1) {
                val bitmap = match[0].captureToImage().asAndroidBitmap()
                val file = ms.toString().padStart(4, '0') + ".png"
                out.resolve(file).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                row.put("file", file).put("width_px", bitmap.width).put("height_px", bitmap.height)
            }
            frames.put(row)
        }
        capture()
        compose.runOnUiThread { visible = true }
        repeat(32) { compose.mainClock.advanceTimeByFrame(); capture() }
        check(frames.getJSONObject(32).getBoolean("window"))
        out.resolve("frames.json").writeText(frames.toString(2))
    }

    @Test fun menuActionsAndDismissRemainAccessible() {
        var open by mutableStateOf(false)
        var selected = -1
        compose.setContent {
            FamilyTheme {
                Box {
                    FamilyButton("Actions", { open = true })
                    FamilyMenu(open, { open = false }, listOf("Rename", "Archive")) { selected = it }
                }
            }
        }
        compose.onNodeWithText("Actions").performClick()
        compose.onNodeWithText("Archive").assertHasClickAction().performClick()
        compose.waitForIdle()
        compose.runOnIdle { check(selected == 1 && !open) }
        compose.onNodeWithText("Archive").assertDoesNotExist()
    }

    @Test fun menu() = record("menu")
    @Test fun dialog() = record("dialog")
    @Test fun editor() = record("editor")
}
