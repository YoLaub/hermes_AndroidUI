package store.johnworld.famille.cooking

import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

sealed interface CookingPhase {
    /** Gather ingredients and equipment before the first step. */
    data object Preparation : CookingPhase
    data class Step(val number: Int) : CookingPhase
    data object Done : CookingPhase
}

/** [pausedSeconds] is what was left when it was paused; null while it runs. */
@Serializable
data class CookingTimer(val id: Int, val totalSeconds: Int, val endsAtMillis: Long, val label: String = "Minuteur", val pausedSeconds: Int? = null) {
    fun remainingSeconds(nowMillis: Long): Int = pausedSeconds ?: ((endsAtMillis - nowMillis + 999) / 1000).coerceAtLeast(0).toInt().coerceAtMost(totalSeconds)
}

/**
 * What a command did: the new state plus what the screen must do about it. Speech is the sentence
 * to read aloud (null for none); the flags are one-off signals, not state.
 */
data class CookingOutcome(
    val state: CookingState,
    val speech: String? = null,
    val silence: Boolean = false,
    val quit: Boolean = false,
    val startedTimer: CookingTimer? = null,
    val cancelledTimers: List<CookingTimer> = emptyList(),
)

/**
 * One cooking session, as an immutable value. Pure: no clock of its own (callers pass the time),
 * no Android. Timers hold an absolute end time, so they stay right if the screen redraws late.
 */
@Serializable
data class CookingState(
    val recipe: CookingRecipe,
    val position: Int = 0,
    val speechRate: Float = 1.0f,
    val timers: List<CookingTimer> = emptyList(),
    private val nextTimerId: Int = 1,
    /** Steps are not read aloud by themselves. */
    val muted: Boolean = false,
) {
    private val total get() = recipe.steps.size

    val phase: CookingPhase
        get() = when {
            position <= 0 -> CookingPhase.Preparation
            position > total -> CookingPhase.Done
            else -> CookingPhase.Step(position)
        }

    val currentStep: String? get() = recipe.steps.getOrNull(position - 1)

    val counter: String
        get() = when (val p = phase) {
            CookingPhase.Preparation -> "Préparation"
            is CookingPhase.Step -> "Étape ${p.number} sur $total"
            CookingPhase.Done -> "Terminé"
        }

    /** The name a timer started here goes by. */
    val stepLabel: String get() = (phase as? CookingPhase.Step)?.let { "Étape ${it.number}" } ?: "Minuteur"

    val voiceLabel: String get() = if (muted) "Voix coupée" else "Voix ${speechRate.toString().removeSuffix(".0").replace('.', ',')}×"

    fun handle(command: CookingCommand, nowMillis: Long): CookingOutcome = when (command) {
        CookingCommand.Next -> when (phase) {
            CookingPhase.Done -> CookingOutcome(this, FINISHED)
            else -> moveTo(position + 1)
        }
        CookingCommand.Previous -> when {
            position <= 0 -> CookingOutcome(this, "Vous êtes au début de la recette.")
            else -> moveTo(position - 1)
        }
        CookingCommand.Repeat -> CookingOutcome(this, reading())
        CookingCommand.Slower -> changeRate(-RATE_STEP, "Je parle moins vite.")
        CookingCommand.Faster -> changeRate(RATE_STEP, "Je parle plus vite.")
        CookingCommand.Silence -> CookingOutcome(this, silence = true)
        CookingCommand.Quit -> CookingOutcome(this, quit = true)
        CookingCommand.CancelTimers -> cancelTimers()
        CookingCommand.ChangeVoice -> changeVoice()
        CookingCommand.Restart -> moveTo(1)
        is CookingCommand.ToggleTimer -> toggleTimer(command.id, nowMillis)
        is CookingCommand.DropTimer -> CookingOutcome(acknowledge(command.id), cancelledTimers = timers.filter { it.id == command.id })
        is CookingCommand.StartTimer -> startTimer(command.seconds, nowMillis)
    }

    fun dueTimers(nowMillis: Long): List<CookingTimer> = timers.filter { it.pausedSeconds == null && it.endsAtMillis <= nowMillis }

    fun acknowledge(timerId: Int): CookingState = copy(timers = timers.filterNot { it.id == timerId })

    private fun moveTo(target: Int): CookingOutcome {
        val moved = copy(position = target.coerceIn(0, total + 1))
        val speech = if (moved.phase == CookingPhase.Done) "Bon appétit !" else moved.reading()
        return CookingOutcome(moved, speech)
    }

    /** What is read aloud here. */
    fun reading(): String = when (val p = phase) {
        CookingPhase.Preparation -> introduction()
        is CookingPhase.Step -> "Étape ${p.number}. ${currentStep.orEmpty()}"
        CookingPhase.Done -> FINISHED
    }

    private fun introduction(): String = buildString {
        append("Préparation. Il vous faut : ${recipe.ingredients.joinToString(", ")}.")
        if (recipe.equipment.isNotEmpty()) append(" Matériel : ${recipe.equipment.joinToString(", ")}.")
        append(" Dites Gaston, suivante, quand vous êtes prêt.")
    }

    private fun changeRate(delta: Float, acknowledgement: String): CookingOutcome {
        val rate = ((speechRate + delta) * 10).roundToInt().div(10f).coerceIn(MIN_RATE, MAX_RATE)
        val changed = copy(speechRate = rate, muted = false)
        // A step is reread at the new speed so the parent hears the change; elsewhere just say so.
        val speech = if (phase is CookingPhase.Step) changed.reading() else acknowledgement
        return CookingOutcome(changed, speech)
    }

    private fun startTimer(seconds: Int?, nowMillis: Long): CookingOutcome {
        val length = seconds ?: recipe.timerSecondsFor(position)
            ?: return CookingOutcome(this, "Dites la durée, par exemple : Gaston, minuteur dix minutes.")
        if (timers.size >= MAX_TIMERS) return CookingOutcome(this, "Il y a déjà trop de minuteurs en cours.")
        val timer = CookingTimer(nextTimerId, length, nowMillis + length * 1000L, label = stepLabel)
        return CookingOutcome(
            state = copy(timers = timers + timer, nextTimerId = nextTimerId + 1),
            speech = "Minuteur de ${DurationText.spoken(length)} lancé.",
            startedTimer = timer,
        )
    }

    private fun toggleTimer(id: Int, nowMillis: Long): CookingOutcome {
        val timer = timers.firstOrNull { it.id == id } ?: return CookingOutcome(this)
        val left = timer.remainingSeconds(nowMillis)
        val changed = if (timer.pausedSeconds == null) timer.copy(pausedSeconds = left)
            else timer.copy(pausedSeconds = null, endsAtMillis = nowMillis + left * 1000L)
        val state = copy(timers = timers.map { if (it.id == id) changed else it })
        return if (changed.pausedSeconds == null) CookingOutcome(state, startedTimer = changed) else CookingOutcome(state, cancelledTimers = listOf(timer))
    }

    private fun changeVoice(): CookingOutcome {
        val changed = when {
            muted -> copy(muted = false, speechRate = VOICES.first())
            else -> VOICES.firstOrNull { it > speechRate + 0.05f }?.let { copy(speechRate = it) } ?: copy(muted = true)
        }
        return if (changed.muted) CookingOutcome(changed, silence = true)
            else CookingOutcome(changed, if (phase is CookingPhase.Step) changed.reading() else "Voici ma voix.")
    }

    /** This state as text, to find it again after leaving the page, or if the phone closes the app. */
    fun kept(nowMillis: Long): String = Json.encodeToString(Kept(this, nowMillis))

    @Serializable
    private data class Kept(val state: CookingState, val at: Long)

    private fun cancelTimers(): CookingOutcome = when (timers.size) {
        0 -> CookingOutcome(this, "Aucun minuteur en cours.")
        1 -> CookingOutcome(copy(timers = emptyList()), "Minuteur annulé.", cancelledTimers = timers)
        else -> CookingOutcome(copy(timers = emptyList()), "Minuteurs annulés.", cancelledTimers = timers)
    }

    companion object {
        const val MAX_TIMERS = 5
        private val VOICES = listOf(0.8f, 1.0f, 1.2f, 1.4f)
        private const val KEPT_MILLIS = 12 * 3_600_000L

        /** What was kept, whatever the recipe; null when it cannot be read. */
        fun reopened(kept: String?): CookingState? = kept?.let { runCatching { Json.decodeFromString<Kept>(it).state }.getOrNull() }

        /** The same dish left a few hours ago goes on where it was; anything else starts from the beginning. */
        fun resumed(kept: String?, recipe: CookingRecipe, nowMillis: Long): CookingState {
            val left = kept?.let { runCatching { Json.decodeFromString<Kept>(it) }.getOrNull() } ?: return CookingState(recipe)
            val same = left.state.recipe.title == recipe.title && left.state.recipe.steps == recipe.steps
            if (nowMillis - left.at > KEPT_MILLIS) return CookingState(recipe)
            if (!same || left.state.phase == CookingPhase.Done) {
                // Two dishes on the same evening: what still runs stays in sight, under the name of its own dish.
                val running = left.state.timers.filter { it.pausedSeconds != null || it.endsAtMillis > nowMillis }
                    .map { if (same || ", " in it.label) it else it.copy(label = "${left.state.recipe.title}, ${it.label.lowercase()}") }
                return CookingState(recipe, timers = running, nextTimerId = left.state.nextTimerId)
            }
            return left.state.copy(recipe = recipe)
        }
        private const val MIN_RATE = 0.6f
        private const val MAX_RATE = 1.6f
        private const val RATE_STEP = 0.2f
        private const val FINISHED = "La recette est terminée."
    }
}
