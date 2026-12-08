package dev.bluscope.diagnostics.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.bluscope.diagnostics.core.model.Severity

/**
 * Instrument palette. Deliberately blue-led (this is a Bluetooth tool) with a
 * severity ramp that stays distinguishable for the most common forms of colour
 * vision deficiency: the severity ramp is also always paired with a text label.
 */
object BluScopeColors {
    val SignalBlue = Color(0xFF2563EB)
    val SignalBlueDark = Color(0xFF1D4ED8)
    val DeepNavy = Color(0xFF0B1220)
    val Slate = Color(0xFF1B2436)
    val Mist = Color(0xFFE8EEF9)

    val Critical = Color(0xFFDC2626)
    val Warning = Color(0xFFD97706)
    val Notice = Color(0xFF0EA5E9)
    val Info = Color(0xFF64748B)
    val Healthy = Color(0xFF059669)

    fun forSeverity(severity: Severity): Color = when (severity) {
        Severity.CRITICAL -> Critical
        Severity.WARNING -> Warning
        Severity.NOTICE -> Notice
        Severity.INFO -> Info
    }

    /** RSSI → colour, matching the LinkQuality buckets in the domain layer. */
    fun forRssi(rssi: Int?): Color = when {
        rssi == null -> Info
        rssi >= -60 -> Healthy
        rssi >= -70 -> Color(0xFF65A30D)
        rssi >= -80 -> Warning
        rssi >= -90 -> Color(0xFFEA580C)
        else -> Critical
    }
}

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF8AB4FF),
    onPrimary = DeepNav(),
    primaryContainer = BluScopeColors.SignalBlueDark,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF9DB8E8),
    background = BluScopeColors.DeepNavy,
    onBackground = Color(0xFFE6EBF5),
    surface = BluScopeColors.Slate,
    onSurface = Color(0xFFE6EBF5),
    surfaceVariant = Color(0xFF27314A),
    onSurfaceVariant = Color(0xFFB9C4D8),
    error = Color(0xFFFF6B6B),
)

private val LightScheme = lightColorScheme(
    primary = BluScopeColors.SignalBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE7FF),
    onPrimaryContainer = Color(0xFF0A2A66),
    secondary = Color(0xFF44567A),
    background = Color(0xFFF7F9FD),
    onBackground = Color(0xFF101828),
    surface = Color.White,
    onSurface = Color(0xFF101828),
    surfaceVariant = BluScopeColors.Mist,
    onSurfaceVariant = Color(0xFF44506A),
    error = BluScopeColors.Critical,
)

private fun DeepNav() = BluScopeColors.DeepNavy

/** Tabular-ish numeric style so RSSI values do not jitter as they update. */
val NumericStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    letterSpacing = 0.sp,
)

@Composable
fun BluScopeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkScheme else LightScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        val context = LocalContext.current
        SideEffect {
            val window = (context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = colors.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colors,
        typography = MaterialTheme.typography,
        content = content,
    )
}
