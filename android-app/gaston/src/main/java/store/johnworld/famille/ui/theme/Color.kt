package store.johnworld.famille.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// From the mock-up tokens (app-gaston-hermes/design). Same roles in both themes; surfaceContainer carries the relief.
class GastonExtraColors(
    val proposal: Color,            // background of a proposal of Gaston (2 dp dashed frame)
    val neumorphHighlight: Color,   // light shadow, top left
    val neumorphShadow: Color,      // dark shadow, bottom right
    val avatarLight: Color, val avatarMid: Color, val avatarDark: Color,
)

val GastonLightColors = lightColorScheme(
    primary = Color(0xFF3E6B52), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC3ECD4), onPrimaryContainer = Color(0xFF00210F),
    secondaryContainer = Color(0xFFC3ECD4), onSecondaryContainer = Color(0xFF00210F),
    background = Color(0xFFFBFCF9), onBackground = Color(0xFF1A1C19),
    surface = Color(0xFFFBFCF9), onSurface = Color(0xFF1A1C19),
    surfaceVariant = Color(0xFFE9E8DF), onSurfaceVariant = Color(0xFF444B45),
    surfaceContainer = Color(0xFFF1F0E8), surfaceContainerLow = Color(0xFFF6F6EF), surfaceContainerHigh = Color(0xFFE9E8DF),
    outline = Color(0xFF727970), outlineVariant = Color(0xFFC3C9C1),
    error = Color(0xFFBA1A1A), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    inverseSurface = Color(0xFF2F312D), inverseOnSurface = Color(0xFFF1F0EA), inversePrimary = Color(0xFFA8D5B8),
)

val GastonDarkColors = darkColorScheme(
    primary = Color(0xFFA8D5B8), onPrimary = Color(0xFF0B3820),
    primaryContainer = Color(0xFF274B39), onPrimaryContainer = Color(0xFFC3ECD4),
    secondaryContainer = Color(0xFF274B39), onSecondaryContainer = Color(0xFFC3ECD4),
    background = Color(0xFF121411), onBackground = Color(0xFFE2E3DD),
    surface = Color(0xFF121411), onSurface = Color(0xFFE2E3DD),
    surfaceVariant = Color(0xFF2A2D29), onSurfaceVariant = Color(0xFFC3C9C1),
    surfaceContainer = Color(0xFF1F221F), surfaceContainerLow = Color(0xFF1A1D1A), surfaceContainerHigh = Color(0xFF2A2D29),
    outline = Color(0xFF8C9390), outlineVariant = Color(0xFF424943),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFE2E3DD), inverseOnSurface = Color(0xFF2F312D), inversePrimary = Color(0xFF3E6B52),
)

val GastonLightExtras = GastonExtraColors(
    proposal = Color(0xFFDAEEDE),
    neumorphHighlight = Color(0xFFFFFFFF), neumorphShadow = Color(0x4C687062),
    avatarLight = Color(0xFFE4F7EC), avatarMid = Color(0xFFA9D6BC), avatarDark = Color(0xFF5F8F75),
)

val GastonDarkExtras = GastonExtraColors(
    proposal = Color(0xFF23362C),
    neumorphHighlight = Color(0x0EFFFFFF), neumorphShadow = Color(0x8C000000),
    avatarLight = Color(0xFFD5F3E1), avatarMid = Color(0xFF7FB895), avatarDark = Color(0xFF2F5C45),
)
