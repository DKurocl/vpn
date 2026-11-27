package com.dku.pixelvpn

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Every icon the app uses, as a Material Symbols Rounded codepoint. The glyphs come from
 * res/font/material_symbols.ttf: the official variable font, subset to these icons with its FILL
 * and wght axes, so an icon can fill in and change weight smoothly, as in Google's own apps.
 */
enum class Glyph(val codepoint: Int) {
    BACK(0xE5C4), CHECK(0xE668), SETTINGS(0xE8B8), SHIELD(0xE9E0), VERIFIED(0xF013), APPS(0xE5C3), LAN(0xE328),
    ALWAYS_ON(0xE863), LOCK(0xE899), PROFILE(0xE73C), EXPORT(0xF090), IMPORT(0xEAF3), TILE(0xE9F6), WIDGET(0xE1BD),
    HAPTICS(0xF2CB), LOG(0xE868), IP(0xE80B), LOCATION(0xF1DB), DNS(0xE875), IPV6(0xE9F4), HANDSHAKE(0xEBCB),
    LATENCY(0xE9E4), DOWN(0xE5DB), UP(0xE5D8), DATA(0xE8D5), TIMER(0xE425), REFRESH(0xE5D5), COPY(0xE14D),
    SEARCH(0xEF7A), WIFI(0xE63E), CELLULAR(0xE202), SERVER(0xF15C), WARNING(0xF083), INFO(0xE88E), POWER(0xF8C7),
    PAUSE(0xE034), PLAY(0xE037), PORT(0xE8BE), SHIELD_LOCK(0xF686), TUNE(0xE429), CLOSE(0xE5CD);

    val text: String = String(Character.toChars(codepoint))
}

private object SymbolFont {
    @Volatile private var typeface: Typeface? = null
    fun get(ctx: android.content.Context): Typeface =
        typeface ?: ctx.resources.getFont(R.font.material_symbols).also { typeface = it }
}

/**
 * A Material Symbol that moves like the ones in Google's apps: [filled] fills it in (for icons
 * with a filled form), [bold] thickens the stroke (a pressed or chosen control), and turning
 * filled or bold gives it a small spring "pop". It animates only when one of those changes.
 */
@Composable
fun AppIcon(
    glyph: Glyph, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface,
    filled: Boolean = false, bold: Boolean = false,
) {
    val ctx = LocalContext.current
    val motion = MaterialTheme.motionScheme
    val fill by animateFloatAsState(if (filled) 1f else 0f, motion.defaultEffectsSpec(), label = "fill")
    val weight by animateFloatAsState(if (bold) 600f else 400f, motion.fastSpatialSpec(), label = "weight")
    val pop = remember { Animatable(1f) }
    val emphasis = filled || bold
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(emphasis) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        if (emphasis) { pop.snapTo(0.82f); pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
    }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = SymbolFont.get(ctx); textAlign = Paint.Align.CENTER } }
    Canvas(modifier.size(24.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
        // 960 units per em with the icon standing on the baseline: an em-sized glyph drawn with
        // its baseline at the bottom fills the box exactly.
        val em = size.minDimension
        paint.textSize = em
        paint.color = color.toArgb()
        paint.fontVariationSettings = String.format(Locale.ROOT, "'FILL' %.3f, 'wght' %.1f", fill, weight)
        drawContext.canvas.nativeCanvas.drawText(glyph.text, size.width / 2, (size.height + em) / 2, paint)
    }
}
