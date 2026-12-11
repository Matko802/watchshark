package watchshark.duckdns.org.ui.compose.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import watchshark.duckdns.org.ui.Uikit

expect fun dynamicSchemeOrNull(darkTheme: Boolean): ColorScheme?

private val FallbackDark = darkColorScheme()

private val AmoledDark = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    tertiaryContainer = Color(0xFF633B48),
    onTertiaryContainer = Color(0xFFFFD8E4),
    surface = Color.Black,
    onSurface = Color(0xFFE6E1E5),
    surfaceDim = Color.Black,
    surfaceBright = Color.Black,
    surfaceVariant = Color.Black,
    onSurfaceVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Color(0xFF0D0D0D),
    surfaceContainerHigh = Color(0xFF141414),
    surfaceContainerHighest = Color(0xFF1C1C1C),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F),
    error = Color(0xFFF2B8B5),
)

private val FallbackLight = lightColorScheme()

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun WatchSharkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    amoled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val useDynamic = dynamicColor && Uikit.hasDynamicColor()
    val colorScheme = when {
        darkTheme && amoled && useDynamic -> {
            val base = dynamicSchemeOrNull(true)
            if (base == null) {
                AmoledDark
            } else {
                base.copy(
                    background = Color.Black,
                    surface = Color.Black,
                    surfaceDim = Color.Black,
                    surfaceBright = Color.Black,
                    surfaceVariant = Color.Black,
                    surfaceContainerLowest = Color.Black,
                    surfaceContainerLow = Color.Black,
                    surfaceContainer = Color(0xFF0D0D0D),
                    surfaceContainerHigh = Color(0xFF141414),
                    surfaceContainerHighest = Color(0xFF1C1C1C),
                )
            }
        }
        darkTheme && amoled -> AmoledDark
        useDynamic -> dynamicSchemeOrNull(darkTheme) ?: if (darkTheme) FallbackDark else FallbackLight
        darkTheme -> FallbackDark
        else -> FallbackLight
    }
    MaterialTheme(
        colorScheme = colorScheme,
        shapes = MetrolistShapes,
        typography = metrolistTypography(),
        content = content,
    )
}
