package store.johnworld.famille

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import store.johnworld.famille.data.KeystoreTokenStore
import store.johnworld.famille.data.PhoneDraftStore
import store.johnworld.famille.data.PhoneKeptStore
import store.johnworld.famille.data.phoneNightChoice
import store.johnworld.famille.relay.GastonApi
import store.johnworld.famille.ui.GastonApp
import store.johnworld.famille.ui.theme.GastonTheme
import store.johnworld.famille.ui.theme.Night

/** Keeps the store alive across rotations; the rules live in [GastonStore]. */
class GastonViewModel(application: Application) : AndroidViewModel(application) {
    val store = GastonStore(KeystoreTokenStore(application), { GastonApi(BuildConfig.RELAY_URL, it) }, viewModelScope, PhoneDraftStore(application),
        PhoneKeptStore(application))

    val night = phoneNightChoice(application)

    /** A receipt shared by another app, until it is taken up. */
    val shared = MutableStateFlow<Uri?>(null)

    init {
        act { start() }
    }

    fun act(gesture: suspend GastonStore.() -> Unit) {
        viewModelScope.launch { store.gesture() }
    }
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<GastonViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeShared(intent)
        setContent {
            val shared by model.shared.collectAsStateWithLifecycle()
            val chosen by model.night.chosen.collectAsStateWithLifecycle()
            val night = isNight(chosen, phone = isSystemInDarkTheme())
            LaunchedEffect(night) { colourBars(night) }
            GastonTheme(Night(night, model.night::choose)) { GastonApp(model.store, shared, onShared = { model.shared.value = null }, act = model::act) }
        }
    }

    /** The clock and the battery stay readable whatever the phone's own colours are. */
    private fun colourBars(night: Boolean) {
        val bars = if (night) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK)
        enableEdgeToEdge(bars, bars)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    private fun takeShared(intent: Intent?) {
        TicketFiles(applicationContext).shared(intent)?.let { model.shared.value = it }
    }
}
