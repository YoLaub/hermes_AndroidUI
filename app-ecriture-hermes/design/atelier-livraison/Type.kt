package atelier.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Fichiers à placer dans res/font (Instrument Sans, licence OFL)
val InstrumentSans = FontFamily(
    Font(R.font.instrument_sans_regular, FontWeight.Normal),
    Font(R.font.instrument_sans_medium, FontWeight.Medium),
    Font(R.font.instrument_sans_semibold, FontWeight.SemiBold),
)

private fun style(size: Int, line: Int, weight: FontWeight) =
    TextStyle(fontFamily = InstrumentSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

val AtelierTypography = Typography(
    displaySmall = style(30, 36, FontWeight.SemiBold),
    headlineMedium = style(25, 32, FontWeight.SemiBold),
    titleLarge = style(22, 28, FontWeight.SemiBold),
    bodyLarge = style(18, 25, FontWeight.Normal),
    bodyMedium = style(16, 22, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.Medium),
)
