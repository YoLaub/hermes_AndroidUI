package store.johnworld.famille

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

fun isNight(chosen: Boolean?, phone: Boolean): Boolean = chosen ?: phone

/** Day or night: the app follows the phone until the parent chooses, then keeps that choice, signed in or not. */
class NightChoice(kept: Boolean?, private val keep: (Boolean) -> Unit) {
    private val current = MutableStateFlow(kept)
    val chosen: StateFlow<Boolean?> = current.asStateFlow()

    fun choose(night: Boolean) {
        current.value = night
        keep(night)
    }
}
