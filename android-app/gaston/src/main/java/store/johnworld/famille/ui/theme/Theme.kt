package store.johnworld.famille.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/** Whether the app is in its night colours, and how to change that. */
class Night(val on: Boolean, val choose: (Boolean) -> Unit)

val LocalNight = staticCompositionLocalOf { Night(false) {} }

val LocalExtras = staticCompositionLocalOf { GastonLightExtras }

@Composable
fun GastonTheme(night: Night, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalNight provides night, LocalExtras provides if (night.on) GastonDarkExtras else GastonLightExtras) {
        MaterialTheme(if (night.on) GastonDarkColors else GastonLightColors, typography = GastonTypography, content = content)
    }
}
