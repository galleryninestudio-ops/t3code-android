package com.t3code.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Exact design tokens mirrored from `upstream/t3code/apps/web/src/index.css` (`@variant dark`)
 * and `upstream/t3code/apps/mobile/generated-uniwind-default-theme-variables.json`.
 */
object T3Colors {
    val Background = Color(0xFF000000)
    val Screen = Color(0xFF0A0A0A)
    val Card = Color(0xFF111111)
    val CardElevated = Color(0xFF1A1B1B)
    val AccentSurface = Color(0xFF191A1D)
    val Foreground = Color(0xFFF5F5F5)
    val ForegroundMuted = Color(0xFFA3A3A3)
    val ForegroundSubtle = Color(0xFF838383)
    val Border = Color(0x14FFFFFF)
    val BorderStrong = Color(0x28FFFFFF)
    val BorderCard = Color(0xFF1E1E22)
    val Input = Color(0xFF111111)
    val InputBorder = Color(0xFF262629)
    val Primary = Color(0xFF346BF1)
    val PrimaryForeground = Color(0xFFFFFFFF)
    val ProminentAction = Color(0xFFF5F5F5)
    val ProminentActionForeground = Color(0xFF0A0A0A)
    val DangerSurface = Color(0xFF301214)
    val DangerBorder = Color(0x52FB414A)
    val DangerText = Color(0xFFFF6467)
    val WarningSurface = Color(0xFF312108)
    val WarningBorder = Color(0x52FE9A00)
    val WarningText = Color(0xFFFFB900)
    val SuccessText = Color(0xFF34D399)
    val UpdateSurface = Color(0xFF121B34)
    val UpdateText = Color(0xFF51A2FF)
}

private val T3DarkColorScheme = darkColorScheme(
    primary = T3Colors.Primary,
    onPrimary = T3Colors.PrimaryForeground,
    primaryContainer = T3Colors.UpdateSurface,
    onPrimaryContainer = T3Colors.UpdateText,
    secondary = T3Colors.CardElevated,
    onSecondary = T3Colors.Foreground,
    secondaryContainer = T3Colors.AccentSurface,
    onSecondaryContainer = T3Colors.Foreground,
    background = T3Colors.Background,
    onBackground = T3Colors.Foreground,
    surface = T3Colors.Screen,
    onSurface = T3Colors.Foreground,
    surfaceVariant = T3Colors.Card,
    onSurfaceVariant = T3Colors.ForegroundMuted,
    surfaceContainer = T3Colors.Card,
    surfaceContainerHigh = T3Colors.CardElevated,
    outline = T3Colors.BorderCard,
    outlineVariant = T3Colors.Border,
    error = T3Colors.DangerText,
    onError = T3Colors.Foreground,
    errorContainer = T3Colors.DangerSurface,
    onErrorContainer = T3Colors.DangerText,
)

@Composable
fun T3CodeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = T3DarkColorScheme,
        typography = Typography(),
        content = content,
    )
}

// Official T3 wordmark path extracted from upstream/t3code/assets/prod/app-icon.icon/Assets/text.svg (128x128 viewBox).
private const val T3_WORDMARK_PATH =
    "M33.4509 93V47.56H15.5309V37H64.3309V47.56H46.4109V93H33.4509Z" +
        "M86.7253 93.96C82.832 93.96 78.9653 93.4533 75.1253 92.44C71.2853 91.3733 68.032 89.88 65.3653 87.96" +
        "L70.4053 78.04C72.5386 79.5867 75.0186 80.8133 77.8453 81.72C80.672 82.6267 83.5253 83.08 86.4053 83.08" +
        "C89.6586 83.08 92.2186 82.44 94.0853 81.16C95.952 79.88 96.8853 78.12 96.8853 75.88" +
        "C96.8853 73.7467 96.0586 72.0667 94.4053 70.84C92.752 69.6133 90.0853 69 86.4053 69H80.4853V60.44" +
        "L96.0853 42.76L97.5253 47.4H68.1653V37H107.365V45.4L91.8453 63.08L85.2853 59.32H89.0453" +
        "C95.9253 59.32 101.125 60.8667 104.645 63.96C108.165 67.0533 109.925 71.0267 109.925 75.88" +
        "C109.925 79.0267 109.099 81.9867 107.445 84.76C105.792 87.48 103.259 89.6933 99.8453 91.4" +
        "C96.432 93.1067 92.0586 93.96 86.7253 93.96Z"

private val parsedT3WordmarkPath: Path by lazy {
    PathParser().parsePathString(T3_WORDMARK_PATH).toPath()
}

@Composable
fun T3LogoMark(
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(T3Colors.Screen)
            .border(1.dp, T3Colors.BorderCard, shape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size * 0.8f)) {
            val sx = this.size.width / 128f
            val sy = this.size.height / 128f
            withTransform({
                scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero)
            }) {
                drawPath(path = parsedT3WordmarkPath, color = T3Colors.Foreground)
            }
        }
    }
}
