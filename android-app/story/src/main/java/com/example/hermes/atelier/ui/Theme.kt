package com.example.hermes.atelier.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hermes.atelier.R

/** The « Sève » palette (design/atelier-livraison/tokens.json), light and dark. */
data class Palette(
    val bg: Color, val card: Color, val ink: Color, val muted: Color, val accent: Color, val onAccent: Color,
    val line: Color, val soft: Color, val inverse: Color, val onInverse: Color, val error: Color,
    val marks: List<Color>, val onMark: Color, val dark: Boolean,
)

private val Light = Palette(
    Color(0xFFEEF1EA), Color(0xFFFAFBF7), Color(0xFF16241C), Color(0xFF4C5D52), Color(0xFF1F5C43), Color.White,
    Color(0xFFC3CDBE), Color(0xFFE3EBDD), Color(0xFF16241C), Color(0xFFEEF1EA), Color(0xFF9A3B2E),
    listOf(Color(0xFF1F5C43), Color(0xFF7A4A12), Color(0xFF245A7A), Color(0xFF7A2E55)), Color.White, false,
)
private val Dark = Palette(
    Color(0xFF0F1A14), Color(0xFF17251D), Color(0xFFEEF1EA), Color(0xFFAFC0B3), Color(0xFF8FC9A8), Color(0xFF0F1A14),
    Color(0xFF34483B), Color(0xFF1F3126), Color(0xFFEEF1EA), Color(0xFF16241C), Color(0xFFF0A595),
    listOf(Color(0xFF8FC9A8), Color(0xFFE0B070), Color(0xFF8CC3E6), Color(0xFFE8A6C8)), Color(0xFF0F1A14), true,
)

private val LocalPalette = staticCompositionLocalOf { Light }
val palette: Palette @Composable get() = LocalPalette.current

/** The leaf-shaped corners: two wide, two tight. */
object Shapes {
    val Story = RoundedCornerShape(32.dp, 12.dp, 32.dp, 12.dp)
    val Card = RoundedCornerShape(28.dp, 12.dp, 28.dp, 12.dp)
    val Item = RoundedCornerShape(20.dp, 8.dp, 20.dp, 8.dp)
    val Button = RoundedCornerShape(26.dp, 10.dp, 26.dp, 10.dp)
    val Sheet = RoundedCornerShape(32.dp, 32.dp, 0.dp, 0.dp)
}

/** Instrument Sans, variable (SIL Open Font License: see fonts-LICENSE-OFL.txt). */
@OptIn(ExperimentalTextApi::class)
private fun weight(value: Int) =
    Font(R.font.instrument_sans, FontWeight(value), variationSettings = FontVariation.Settings(FontVariation.weight(value)))

private val InstrumentSans = FontFamily(weight(400), weight(500), weight(600))

private fun style(size: Int, line: Double, weight: Int) =
    TextStyle(fontFamily = InstrumentSans, fontSize = size.sp, lineHeight = (size * line).sp, fontWeight = FontWeight(weight))

object Type {
    val Title = style(30, 1.2, 600)
    val Question = style(25, 1.3, 600)
    val Heading = style(22, 1.3, 600)
    val Drop = style(24, 1.4, 400)
    val Large = style(17, 1.4, 400)
    val Body = style(16, 1.4, 400)
    val Strong = style(16, 1.3, 600)
    val Small = style(14, 1.4, 400)
    val SmallStrong = style(14, 1.4, 600)
}

@Composable
fun AtelierTheme(content: @Composable () -> Unit) {
    val p = if (isSystemInDarkTheme()) Dark else Light
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(primary = p.accent, onPrimary = p.onAccent, background = p.bg, onBackground = p.ink, surface = p.card,
        onSurface = p.ink, onSurfaceVariant = p.muted, secondaryContainer = p.soft, outline = p.muted, outlineVariant = p.line,
        error = p.error, inverseSurface = p.inverse, inverseOnSurface = p.onInverse)
    MaterialTheme(scheme, typography = Typography(bodyLarge = Type.Body, bodyMedium = Type.Body, labelLarge = Type.Strong)) {
        CompositionLocalProvider(LocalPalette provides p, content = content)
    }
}
