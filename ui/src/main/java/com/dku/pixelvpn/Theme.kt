@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.dku.pixelvpn

import androidx.compose.ui.unit.Density

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.TextStyle

/** Google Sans Flex at its standard roundedness with optical sizing, exactly as in Earbuds and Music. */
private fun Density.flex(style: TextStyle): TextStyle {
    val weight = style.fontWeight ?: FontWeight.Normal
    val size = if (style.fontSize.isSp) style.fontSize.toDp().value else 14f
    val family = FontFamily(
        Font(
            R.font.google_sans_flex, weight = weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("opsz", size.coerceIn(6f, 144f)),
            ),
        ),
    )
    return style.copy(fontFamily = family)
}

@Composable
private fun appTypography(): Typography {
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(density) {
        with(density) {
            val t = Typography()
            Typography(
                displayLarge = flex(t.displayLarge), displayMedium = flex(t.displayMedium), displaySmall = flex(t.displaySmall),
                headlineLarge = flex(t.headlineLarge), headlineMedium = flex(t.headlineMedium), headlineSmall = flex(t.headlineSmall),
                titleLarge = flex(t.titleLarge), titleMedium = flex(t.titleMedium), titleSmall = flex(t.titleSmall),
                bodyLarge = flex(t.bodyLarge), bodyMedium = flex(t.bodyMedium), bodySmall = flex(t.bodySmall),
                labelLarge = flex(t.labelLarge), labelMedium = flex(t.labelMedium), labelSmall = flex(t.labelSmall),
                displayLargeEmphasized = flex(t.displayLargeEmphasized), displayMediumEmphasized = flex(t.displayMediumEmphasized),
                displaySmallEmphasized = flex(t.displaySmallEmphasized), headlineLargeEmphasized = flex(t.headlineLargeEmphasized),
                headlineMediumEmphasized = flex(t.headlineMediumEmphasized), headlineSmallEmphasized = flex(t.headlineSmallEmphasized),
                titleLargeEmphasized = flex(t.titleLargeEmphasized), titleMediumEmphasized = flex(t.titleMediumEmphasized),
                titleSmallEmphasized = flex(t.titleSmallEmphasized), bodyLargeEmphasized = flex(t.bodyLargeEmphasized),
                bodyMediumEmphasized = flex(t.bodyMediumEmphasized), bodySmallEmphasized = flex(t.bodySmallEmphasized),
                labelLargeEmphasized = flex(t.labelLargeEmphasized), labelMediumEmphasized = flex(t.labelMediumEmphasized),
                labelSmallEmphasized = flex(t.labelSmallEmphasized),
            )
        }
    }
}

@Composable
fun AppTheme(dynamic: Boolean = true, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = when {
        dynamic -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(
            primary = Color(0xFFAAC7FF), onPrimary = Color(0xFF0A305F),
            primaryContainer = Color(0xFF284777), onPrimaryContainer = Color(0xFFD6E3FF),
            surface = Color(0xFF111318), surfaceContainerLowest = Color(0xFF0C0E13),
            surfaceContainerLow = Color(0xFF191C20), surfaceContainer = Color(0xFF1D2024),
            surfaceContainerHigh = Color(0xFF282A2F), surfaceContainerHighest = Color(0xFF33353A),
            onSurface = Color(0xFFE2E2E9), onSurfaceVariant = Color(0xFFC4C6D0),
            secondaryContainer = Color(0xFF3E4759), onSecondaryContainer = Color(0xFFDAE2F9),
            outlineVariant = Color(0xFF44474F),
            secondary = Color(0xFFBEC6DC), tertiary = Color(0xFFDDBCE0), tertiaryContainer = Color(0xFF573E5C), onTertiaryContainer = Color(0xFFFDD7FA),
            primaryFixed = Color(0xFFD6E3FF), primaryFixedDim = Color(0xFFAAC7FF), onPrimaryFixed = Color(0xFF001B3E), onPrimaryFixedVariant = Color(0xFF284777),
            secondaryFixed = Color(0xFFDAE2F9), secondaryFixedDim = Color(0xFFBEC6DC), onSecondaryFixed = Color(0xFF131C2B), onSecondaryFixedVariant = Color(0xFF3E4759),
            tertiaryFixed = Color(0xFFFDD7FA), tertiaryFixedDim = Color(0xFFE0BBDD), onTertiaryFixed = Color(0xFF2A122C), onTertiaryFixedVariant = Color(0xFF573E5C),
        )
        else -> lightColorScheme(
            primary = Color(0xFF415F91), onPrimary = Color.White,
            primaryContainer = Color(0xFFD6E3FF), onPrimaryContainer = Color(0xFF284777),
            surface = Color(0xFFF9F9FF), surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFF3F3FA), surfaceContainer = Color(0xFFEDEDF4),
            surfaceContainerHigh = Color(0xFFE7E8EE), surfaceContainerHighest = Color(0xFFE2E2E9),
            onSurface = Color(0xFF191C20), onSurfaceVariant = Color(0xFF44474E),
            secondaryContainer = Color(0xFFDAE2F9), onSecondaryContainer = Color(0xFF3E4759),
            outlineVariant = Color(0xFFC4C6D0),
            secondary = Color(0xFF565F71), tertiary = Color(0xFF705575), tertiaryContainer = Color(0xFFFDD7FA), onTertiaryContainer = Color(0xFF573E5C),
            primaryFixed = Color(0xFFD6E3FF), primaryFixedDim = Color(0xFFAAC7FF), onPrimaryFixed = Color(0xFF001B3E), onPrimaryFixedVariant = Color(0xFF284777),
            secondaryFixed = Color(0xFFDAE2F9), secondaryFixedDim = Color(0xFFBEC6DC), onSecondaryFixed = Color(0xFF131C2B), onSecondaryFixedVariant = Color(0xFF3E4759),
            tertiaryFixed = Color(0xFFFDD7FA), tertiaryFixedDim = Color(0xFFE0BBDD), onTertiaryFixed = Color(0xFF2A122C), onTertiaryFixedVariant = Color(0xFF573E5C),
        )
    }
    MaterialExpressiveTheme(colorScheme = colors, typography = appTypography(), motionScheme = MotionScheme.expressive(), content = content)
}

/** The same surface steps as Earbuds and Android 17's Settings: page, rows, controls on rows. */
object Surfaces {
    val page: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.surfaceContainer
    val card: Color
        @Composable @ReadOnlyComposable
        get() = with(MaterialTheme.colorScheme) { if (surface.luminance() < 0.5f) surfaceContainerHigh else surfaceBright }
    val control: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.surfaceContainerHighest
}

/** Shared dimensions, the same as Earbuds. */
internal object UiTokens {
    val pageInset = 16.dp
    val pageSectionGap = 20.dp
    val sectionLabelGap = 8.dp
    val minTouchTarget = 48.dp
}
