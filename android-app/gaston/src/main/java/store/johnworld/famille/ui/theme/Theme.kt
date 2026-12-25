package store.johnworld.famille.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalExtras = staticCompositionLocalOf { GastonLightExtras }

@Composable
fun GastonTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalExtras provides if (dark) GastonDarkExtras else GastonLightExtras) {
        MaterialTheme(if (dark) GastonDarkColors else GastonLightColors, typography = GastonTypography, content = content)
    }
}
