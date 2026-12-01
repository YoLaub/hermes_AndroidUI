package com.example.hermes.budget.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.hermes.budget.R

/** Colors of spec §8. Light only in this version. */
object BudgetColors {
    val Text = Color(0xFF15191F)
    val TextSecondary = Color(0xFF5A6472)
    val Background = Color(0xFFF3F4F6)
    val Surface = Color(0xFFFFFFFF)
    val Rule = Color(0xFFDDE1E6)
    val Accent = Color(0xFF0E6B68)
    val Positive = Color(0xFF1D7447)
    val Negative = Color(0xFFB3321F)
    val Warning = Color(0xFFA15C00)
    val WarningText = Color(0xFF7A4A00)
    val WarningBackground = Color(0xFFFFF1D6)

    /** The six category colors, in the order of the design. */
    val Categories = listOf(
        Color(0xFF0E6B68), Color(0xFF2F5FA7), Color(0xFFB8741A),
        Color(0xFF7A5AA6), Color(0xFF5F6B78), Color(0xFF98A2AD),
    )
}

val PlexSans = FontFamily(
    Font(R.font.ibm_plex_sans_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_semibold, FontWeight.SemiBold),
)

/** Sizes of spec §8: page title 20, key figure 38, body 15, secondary 12–13. Figures use tabular digits. */
object BudgetType {
    private val base = TextStyle(fontFamily = PlexSans, color = BudgetColors.Text, fontFeatureSettings = "tnum")
    val PageTitle = base.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    val KeyFigure = base.copy(fontSize = 38.sp, fontWeight = FontWeight.SemiBold, lineHeight = 44.sp)
    val Body = base.copy(fontSize = 15.sp, lineHeight = 21.sp)
    val BodyStrong = Body.copy(fontWeight = FontWeight.Medium)
    val Secondary = base.copy(fontSize = 13.sp, lineHeight = 18.sp, color = BudgetColors.TextSecondary)
    val Small = base.copy(fontSize = 12.sp, lineHeight = 16.sp, color = BudgetColors.TextSecondary)
}

@Composable
fun BudgetTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = BudgetColors.Accent,
            onPrimary = BudgetColors.Surface,
            background = BudgetColors.Background,
            onBackground = BudgetColors.Text,
            surface = BudgetColors.Surface,
            onSurface = BudgetColors.Text,
            onSurfaceVariant = BudgetColors.TextSecondary,
            outline = BudgetColors.Rule,
            outlineVariant = BudgetColors.Rule,
            error = BudgetColors.Negative,
            secondaryContainer = Color(0xFFDDEEEC),
            onSecondaryContainer = BudgetColors.Accent,
        ),
        // Material components pick their own content color (white on a filled button): no color in these styles.
        typography = Typography(
            bodyLarge = BudgetType.Body.copy(color = Color.Unspecified),
            bodyMedium = BudgetType.Body.copy(color = Color.Unspecified),
            bodySmall = BudgetType.Small.copy(color = Color.Unspecified),
            titleLarge = BudgetType.PageTitle.copy(color = Color.Unspecified),
            labelMedium = BudgetType.Small.copy(color = Color.Unspecified),
            labelLarge = BudgetType.BodyStrong.copy(color = Color.Unspecified),
        ),
        content = content,
    )
}
