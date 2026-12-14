package com.example.hermes.tdah.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.R

/** The dark warm palette of the mock-ups (spec §7): no bright red; every state is an icon, a word and a tint. */
object TdahColors {
    /** The screen. */
    val Background = Color(0xFF13161B)
    /** Cards, rows, sheets and the bottom bar: one step up from the screen. */
    val Card = Color(0xFF1C2026)
    /** Buttons, gestures and fields: one step up from the cards, so they stand out on them. */
    val Surface = Color(0xFF272C34)
    val Deep = Color(0xFF13161B)
    val Rule = Color(0xFF3A414C)
    val Outline = Color(0xFF4A525E)
    val Text = Color(0xFFF3F0EA)
    val TextSecondary = Color(0xFFAEB5C0)
    val Accent = Color(0xFFF2B968)
    val OnAccent = Color(0xFF1D1608)
    val AccentTint = Color(0xFF3E3831)
    /** The bottom bar's active tab: a tinted pill, since « Faire » is the only solid amber fill (board). */
    val ActiveTab = Color(0xFF473F33)
    val Coral = Color(0xFFF0A08B)
    val CoralTint = Color(0xFF3E3436)
    val Teal = Color(0xFF8FCBC1)
    val TealTint = Color(0xFF2E3B3F)
    val Green = Color(0xFFA9D49A)
    val GreenTint = Color(0xFF333D39)
    val Lavender = Color(0xFFB9B7F0)
    val LavenderTint = Color(0xFF353846)
    /** State pills without a colour of their own (Vue d’ensemble mock-up): « À faire », then muted ones. */
    val NeutralTint = Color(0xFF3E4145)
    val MutedTint = Color(0xFF33383F)
}

/** The bundled fonts (res/font, SIL Open Font License: see fonts-LICENSE-OFL.txt). */
object TdahFonts {
    /** Fraunces is variable; its axes are pinned to the board's Fraunces 500 at display size (minSdk 26 applies them). */
    @OptIn(ExperimentalTextApi::class)
    val Fraunces = FontFamily(
        Font(R.font.fraunces, FontWeight.Medium,
            variationSettings = FontVariation.Settings(FontVariation.weight(500), FontVariation.Setting("opsz", 32f))),
    )
    val Atkinson = FontFamily(
        Font(R.font.atkinson_regular, FontWeight.Normal),
        Font(R.font.atkinson_bold, FontWeight.Bold),
    )
}

/** Sizes of the mock-ups, never under 14. Fraunces marks the current action (and sheet headings, as on the board). */
object TdahType {
    private val base = TextStyle(color = TdahColors.Text, fontFamily = TdahFonts.Atkinson)
    val Action = base.copy(fontFamily = TdahFonts.Fraunces, fontWeight = FontWeight.Medium, fontSize = 32.sp, lineHeight = 38.sp)
    val Heading = base.copy(fontFamily = TdahFonts.Fraunces, fontWeight = FontWeight.Medium, fontSize = 26.sp, lineHeight = 32.sp)
    val PageTitle = base.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val Body = base.copy(fontSize = 17.sp, lineHeight = 26.sp)
    val BodyStrong = Body.copy(fontWeight = FontWeight.Bold)
    val Secondary = base.copy(fontSize = 15.sp, lineHeight = 22.sp, color = TdahColors.TextSecondary)
    val Label = base.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun TdahTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = TdahColors.Accent, onPrimary = TdahColors.OnAccent,
            background = TdahColors.Background, onBackground = TdahColors.Text,
            surface = TdahColors.Background, onSurface = TdahColors.Text,
            surfaceContainer = TdahColors.Surface, surfaceContainerLow = TdahColors.Surface,
            surfaceContainerHigh = TdahColors.Surface, surfaceContainerHighest = TdahColors.Surface,
            onSurfaceVariant = TdahColors.TextSecondary, outline = TdahColors.Outline, outlineVariant = TdahColors.Rule,
            error = TdahColors.Coral, secondaryContainer = TdahColors.AccentTint, onSecondaryContainer = TdahColors.Text,
        ),
        typography = Typography(
            bodyLarge = TdahType.Body.copy(color = Color.Unspecified),
            bodyMedium = TdahType.Body.copy(color = Color.Unspecified),
            bodySmall = TdahType.Secondary.copy(color = Color.Unspecified),
            labelLarge = TdahType.Label.copy(color = Color.Unspecified, fontSize = 16.sp),
            labelMedium = TdahType.Label.copy(color = Color.Unspecified),
        ),
        content = content,
    )
}
