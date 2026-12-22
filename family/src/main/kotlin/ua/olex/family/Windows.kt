package ua.olex.family

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Standard anchored actions. Place inside the same Box as the button that opens the menu. */
@Composable
fun FamilyMenu(expanded: Boolean, onDismiss: () -> Unit, actions: List<String>, onAction: (Int) -> Unit) {
    FamilyMenu(expanded, onDismiss, actions, leading = null, onAction = onAction)
}

/** A focusable Material-positioned menu. The aperture grows while glyphs keep their own shape. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FamilyMenu(expanded: Boolean, onDismiss: () -> Unit, actions: List<String>,
    leading: (@Composable (Int) -> Unit)?, onAction: (Int) -> Unit) {
    val phase = remember { Animatable(0f) }
    val still = decorationOff
    LaunchedEffect(expanded, still) {
        val target = if (expanded) 1f else 0f
        if (still) phase.snapTo(target)
        else phase.animateTo(target, tween(if (expanded) FamilyMotion.menuOpen else FamilyMotion.menuClose,
            easing = LinearEasing))
    }
    if (!expanded && phase.value <= 0f) return
    val position = MenuDefaults.rememberDropdownMenuPopupPositionProvider(MenuAnchorPosition.Below)
    val scroll = rememberScrollState()
    Popup(popupPositionProvider = position, onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)) {
        val reveal = Modifier.graphicsLayer {
            alpha = (phase.value * 5f).coerceIn(0f, 1f)
        }.drawWithCache {
            val aperture = Path()
            onDrawWithContent {
                val w = size.width * FamilyMotion.menuExtent(phase.value, false)
                val h = size.height * FamilyMotion.menuExtent(phase.value, true)
                val pivot = position.transformOrigin
                val left = (size.width - w) * pivot.pivotFractionX
                val top = (size.height - h) * pivot.pivotFractionY
                val radius = minOf(24.dp.toPx(), w / 2f, h / 2f)
                aperture.reset()
                aperture.addRoundRect(RoundRect(left, top, left + w, top + h, CornerRadius(radius)))
                clipPath(aperture) { this@onDrawWithContent.drawContent() }
            }
        }
        Surface(modifier = reveal, shape = RoundedCornerShape(24.dp), color = Surfaces.control) {
            Column(Modifier.widthIn(min = 196.dp).width(IntrinsicSize.Max)
                .verticalScroll(scroll).padding(vertical = 10.dp)) {
                actions.forEachIndexed { index, label ->
                    DropdownMenuItem(text = { Text(label) }, leadingIcon = leading?.let { icon -> { icon(index) } },
                        onClick = { onDismiss(); onAction(index) })
                }
            }
        }
    }
}

/** A short decision or edit with a title and the family's normal button and field semantics. */
@Composable
fun FamilyDialog(title: String, onDismiss: () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit, content: @Composable () -> Unit) {
    // Text-entry and confirmation dialogs use the standard Material headline. It scales
    // with system type and keeps the existing large-font layout for generated apps.
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = content,
        confirmButton = confirmButton, dismissButton = dismissButton)
}

/** A compact Settings-style dialog for a short list of choices. */
@Composable
fun FamilyChoiceDialog(title: String, onDismiss: () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit, content: @Composable () -> Unit) {
    val titleStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, style = titleStyle) },
        modifier = Modifier.padding(horizontal = 27.dp).widthIn(max = 560.dp).fillMaxWidth(),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        text = content, confirmButton = confirmButton, dismissButton = dismissButton)
}

/** A transient editor entered from a Clock-style card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyEditorSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state,
        dragHandle = { BottomSheetDefaults.DragHandle(width = 60.dp, height = 4.dp, color = MaterialTheme.colorScheme.outline) },
        modifier = Modifier.fillMaxWidth(), content = content)
}
