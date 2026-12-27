package app.transitil.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import app.transitil.R

private val Dark = darkColorScheme(
    primary = Color(0xFF5AD1C0), onPrimary = Color(0xFF06221E),
    primaryContainer = Color(0xFF134E46), onPrimaryContainer = Color(0xFFD5F5EF),
    background = Color(0xFF0D1716), onBackground = Color(0xFFEDF4F2),
    surface = Color(0xFF0D1716), onSurface = Color(0xFFEDF4F2),
    surfaceContainer = Color(0xFF172423), surfaceContainerHigh = Color(0xFF22322F), surfaceContainerLow = Color(0xFF172423),
    onSurfaceVariant = Color(0xFFA5B8B4), outlineVariant = Color(0xFF2C403C),
    secondaryContainer = Color(0xFF22322F), onSecondaryContainer = Color(0xFF5AD1C0),
)
private val Light = lightColorScheme(
    primary = Color(0xFF0B6E63), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE5), onPrimaryContainer = Color(0xFF06342E),
    background = Color(0xFFF3F6F5), onBackground = Color(0xFF10211F),
    surface = Color(0xFFF3F6F5), onSurface = Color(0xFF10211F),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFE4ECEA), surfaceContainerLow = Color.White,
    onSurfaceVariant = Color(0xFF4C605C), outlineVariant = Color(0xFFD3DEDB),
    secondaryContainer = Color(0xFFE4ECEA), onSecondaryContainer = Color(0xFF0B6E63),
)

@OptIn(ExperimentalTextApi::class)
private val Rubik = FontFamily(
    listOf(400, 500, 600, 700).map {
        Font(R.font.rubik, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

private val Type = Typography().run {
    fun androidx.compose.ui.text.TextStyle.r(w: Int? = null) =
        copy(fontFamily = Rubik, letterSpacing = 0.sp, fontWeight = w?.let { FontWeight(it) } ?: fontWeight)
    copy(
        headlineMedium = headlineMedium.r(700), headlineSmall = headlineSmall.r(700),
        titleLarge = titleLarge.r(700), titleMedium = titleMedium.r(600), titleSmall = titleSmall.r(600),
        bodyLarge = bodyLarge.r(), bodyMedium = bodyMedium.r(), bodySmall = bodySmall.r(),
        labelLarge = labelLarge.r(600), labelMedium = labelMedium.r(500), labelSmall = labelSmall.r(500),
    )
}

/** The whole app is in Hebrew, so it is right-to-left even on a phone set to another language. */
@Composable
fun TransitTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
    }
}
