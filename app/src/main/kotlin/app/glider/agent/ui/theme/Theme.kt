package app.glider.agent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.glider.agent.R

/** Glider's palette: warm neutrals, a persimmon accent, deep sage for "done". All text pairs pass 4.5:1. */
object GliderColors {
    val Cream = Color(0xFFFAF6F1)
    val Card = Color(0xFFFFFFFF)
    val Ink = Color(0xFF2A2420)
    val Body = Color(0xFF4E463F)
    val Muted = Color(0xFF6E645B)
    val Hint = Color(0xFF8A7F75)
    val Chevron = Color(0xFFA39A91)
    val Border = Color(0xFFEADFD3)
    val CardBorder = Color(0xFFEFE6DC)
    val Divider = Color(0xFFF3ECE4)
    val Fill = Color(0xFFF3ECE4)
    val Tile = Color(0xFFF6EFE8)
    val Accent = Color(0xFFC4501F)
    val AccentText = Color(0xFFA63F14)
    val AccentTint = Color(0xFFFCE9DF)
    val AccentWash = Color(0xFFFCEFE8)
    val Sage = Color(0xFF2F7D5B)
    val SageText = Color(0xFF1F5C42)
    val SageTint = Color(0xFFEAF4EE)
    val AmberTint = Color(0xFFFFF0DA)
    val AmberText = Color(0xFF7A4A00)
    val Danger = Color(0xFFB4401A)
}

/** Plus Jakarta Sans, one variable font file; each weight sets the font's weight axis. */
val Jakarta = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { w ->
        Font(R.font.plus_jakarta_sans, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
    },
)

private fun style(size: Int, weight: FontWeight, line: Float = 1.35f, tracking: Float = 0f) = TextStyle(
    fontFamily = Jakarta,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * line).sp,
    letterSpacing = (size * tracking).sp,
)

private val GliderType = Typography(
    displaySmall = style(30, FontWeight.ExtraBold, 1.15f, -0.025f),
    headlineMedium = style(26, FontWeight.ExtraBold, 1.2f, -0.02f),
    headlineSmall = style(24, FontWeight.ExtraBold, 1.2f, -0.02f),
    titleLarge = style(20, FontWeight.ExtraBold, 1.25f, -0.01f),
    titleMedium = style(17, FontWeight.ExtraBold, 1.3f),
    titleSmall = style(15, FontWeight.Bold, 1.3f),
    bodyLarge = style(16, FontWeight.Medium, 1.45f),
    bodyMedium = style(15, FontWeight.Medium, 1.5f),
    bodySmall = style(13, FontWeight.Medium, 1.45f),
    labelLarge = style(16, FontWeight.Bold, 1.2f),
    labelMedium = style(14, FontWeight.SemiBold, 1.2f),
    labelSmall = style(12, FontWeight.Bold, 1.2f),
)

@Composable
fun GliderTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = GliderColors.Accent,
        onPrimary = Color.White,
        primaryContainer = GliderColors.AccentTint,
        onPrimaryContainer = GliderColors.AccentText,
        secondary = GliderColors.Sage,
        onSecondary = Color.White,
        background = GliderColors.Cream,
        onBackground = GliderColors.Ink,
        surface = GliderColors.Card,
        onSurface = GliderColors.Ink,
        surfaceVariant = GliderColors.Fill,
        onSurfaceVariant = GliderColors.Muted,
        outline = GliderColors.Border,
        outlineVariant = GliderColors.Divider,
        error = GliderColors.Danger,
    )
    MaterialTheme(colorScheme = scheme, typography = GliderType, content = content)
}
