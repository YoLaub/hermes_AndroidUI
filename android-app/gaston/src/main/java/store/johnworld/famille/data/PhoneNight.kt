package store.johnworld.famille.data

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import store.johnworld.famille.NightChoice

/** Read at once, not in the background: the first image is already in the right colours. */
fun phoneNightChoice(context: Context): NightChoice {
    val kept = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    return NightChoice(if (kept.contains(NIGHT)) kept.getBoolean(NIGHT, false) else null) { night ->
        kept.edit { putBoolean(NIGHT, night) }
        // The opening screen is drawn by Android, before the app: it has to be told.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(UiModeManager::class.java)
            .setApplicationNightMode(if (night) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO)
    }
}

private const val NIGHT = "night"
