package store.johnworld.famille

import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import store.johnworld.famille.data.DraftStore
import store.johnworld.famille.data.TokenStore
import store.johnworld.famille.drawing.DrawnShape
import store.johnworld.famille.drawing.parseDrawing
import store.johnworld.famille.relay.GastonApi
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.relay.RelayRefusal
import store.johnworld.famille.relay.ShoppingItem
import store.johnworld.famille.relay.ShoppingList
import store.johnworld.famille.relay.ShoppingSuggestion
import store.johnworld.famille.relay.StockItem
import store.johnworld.famille.relay.Today

enum class SignInProblem { Refused, Network, Server, NotStored }

sealed interface Session {
    data object Starting : Session
    data class SignedOut(val problem: SignInProblem? = null, val checking: Boolean = false) : Session
    data object SignedIn : Session
}

sealed interface Undo {
    /** Undone by the relay, which refuses when something changed since. */
    data class Change(val changeId: String) : Undo
    data class Tick(val itemId: String, val checked: Boolean) : Undo
    /** Two exchanges are undone by doing them again. */
    data class Meals(val first: MealSlot, val second: MealSlot) : Undo
    data class Proposed(val proposalId: String, val first: MealSlot, val second: MealSlot) : Undo
}

/** The dark bar at the bottom: what just happened, and how to take it back. */
data class Notice(val text: String, val undo: Undo? = null, val toShopping: Boolean = false)

data class GastonState(
    val session: Session = Session.Starting,
    val today: Today? = null,
    val proposals: List<Proposal> = emptyList(),
    val list: ShoppingList? = null,
    val suggestions: List<ShoppingSuggestion> = emptyList(),
    val drawings: Map<String, List<DrawnShape>> = emptyMap(),
    /** The last reading failed: what is on screen may be old. */
    val offline: Boolean = false,
    /** The proposal whose decision is on its way. */
    val deciding: String? = null,
    val closing: Boolean = false,
    val notice: Notice? = null,
    val meals: MealsState = MealsState(),
    val chat: ChatState = ChatState(),
    /** What is at home; null until it was read. */
    val stock: List<StockItem>? = null,
    /** The receipt being read, or what came of it; null when there is none. */
    val ticket: TicketReading? = null,
    /** Gaston is making a shopping list. */
    val listAsked: Boolean = false,
)

/**
 * What the screens show and every gesture of the parent. A gesture is sent once: nothing here tries again by itself,
 * and a decision that got no answer stays to be made (SPEC-gaston-hermes §6).
 */
class GastonStore(
    private val tokens: TokenStore,
    private val connect: (String) -> GastonApi,
    internal val scope: CoroutineScope,
    internal val drafts: DraftStore,
    internal val io: CoroutineContext = Dispatchers.IO,
    internal val clock: () -> LocalDateTime = { LocalDateTime.now(ZoneId.of("Europe/Paris")) },
) {
    internal val current = MutableStateFlow(GastonState())
    val state: StateFlow<GastonState> = current.asStateFlow()

    private var api: GastonApi? = null
    private var ticksUnderWay = 0
    private var drawing: Job? = null

    /** The last add without an answer: the same words again are the same gesture, so the relay adds them once. */
    private var unanswered: Triple<String, String?, String>? = null

    suspend fun start() {
        val token = tokens.read()
        if (token == null) {
            current.value = GastonState(session = Session.SignedOut())
            return
        }
        api = connect(token)
        current.value = signedIn()
        refresh()
    }

    suspend fun signIn(pasted: String) {
        val token = pasted.trim()
        // A header holds visible ASCII only; anything else cannot be a token and would crash the request.
        if (token.isEmpty() || token.any { it !in '!'..'~' }) return signedOut(SignInProblem.Refused)
        current.value = GastonState(session = Session.SignedOut(checking = true))
        val candidate = connect(token)
        try {
            withContext(io) { candidate.today() }
        } catch (refusal: RelayRefusal) {
            return signedOut(if (refusal.code == 401) SignInProblem.Refused else SignInProblem.Server)
        } catch (_: IOException) {
            return signedOut(SignInProblem.Network)
        }
        if (!tokens.save(token)) return signedOut(SignInProblem.NotStored)
        api = candidate
        current.value = signedIn()
        refresh()
    }

    private suspend fun signedIn() =
        GastonState(session = Session.SignedIn, meals = MealsState(week = mondayOf(clock().toLocalDate()), draft = drafts.readDraft()))

    suspend fun signOut() {
        tokens.forget()
        drafts.keepDraft(null)
        signedOut(null)
    }

    private fun signedOut(problem: SignInProblem?) {
        api = null
        unanswered = null
        current.value = GastonState(session = Session.SignedOut(problem))
    }

    suspend fun refresh() {
        attempt(onFailure = { current.update { it.copy(offline = true) } }) { api ->
            val today = api.today()
            val proposals = api.proposals()
            val list = api.shoppingList()
            val suggestions = api.suggestions()
            val stock = api.stock();
            { state: GastonState ->
                // A tick on its way is newer than this reading.
                state.copy(today = today, proposals = proposals, list = if (ticksUnderWay == 0) list else state.list,
                    suggestions = suggestions, stock = stock, offline = false)
            }
        }
        refreshMeals()
    }

    /** One loader at a time; whatever it did not see is asked for at the next reading. */
    internal fun loadDrawings() {
        val api = api ?: return
        if (drawing?.isActive == true) return
        val state = current.value
        val shown = state.today?.weekMeals.orEmpty() + state.meals.weeks.values.flatten()
        val missing = (shown.mapNotNull { it.drawingId } + state.meals.book.orEmpty().mapNotNull { it.drawingId }).toSet() - state.drawings.keys
        if (missing.isEmpty()) return
        drawing = scope.launch {
            for (id in missing) {
                val shapes = try {
                    withContext(io) { parseDrawing(api.drawing(id)) }
                } catch (_: IOException) {
                    return@launch
                } catch (_: RelayRefusal) {
                    null
                }
                if (this@GastonStore.api !== api) return@launch
                current.update { it.copy(drawings = it.drawings + (id to shapes.orEmpty())) }
            }
        }
    }

    /** True when the relay has it, so that the field can be emptied. */
    suspend fun add(label: String, quantityText: String?): Boolean {
        val words = label.trim()
        if (words.isEmpty()) return false
        val key = unanswered?.takeIf { it.first == words && it.second == quantityText }?.third ?: UUID.randomUUID().toString()
        unanswered = Triple(words, quantityText, key)
        return attempt(onFailure = { say("Pas de réponse : « $words » n’est peut-être pas ajouté. Réessayez.") }) { api ->
            val list = api.addItem(words, quantityText, key);
            { state: GastonState -> state.copy(list = list, notice = Notice("$words : ajouté", list.changeId?.let(Undo::Change))) }
        }.also { if (it) unanswered = null }
    }

    suspend fun setChecked(item: ShoppingItem, checked: Boolean) = tick(item.itemId, checked, undoing = false)

    private suspend fun tick(itemId: String, checked: Boolean, undoing: Boolean) {
        val list = current.value.list ?: return
        val label = list.items.firstOrNull { it.itemId == itemId }?.label ?: return
        show(itemId, checked)
        current.update {
            it.copy(notice = if (undoing) null
                else Notice(if (checked) "$label : dans le panier" else "$label : à acheter", Undo.Tick(itemId, !checked)))
        }
        ticksUnderWay++
        try {
            attempt(onFailure = {
                show(itemId, !checked)
                say("Pas de réponse : « $label » n’a pas changé.")
            }) { api ->
                val answer = api.setChecked(list.listId, itemId, checked);
                { state: GastonState -> if (ticksUnderWay == 1) state.copy(list = answer) else state }
            }
        } finally {
            ticksUnderWay--
        }
    }

    private fun show(itemId: String, checked: Boolean) = current.update { state ->
        state.copy(list = state.list?.let { list ->
            list.copy(items = list.items.map { if (it.itemId == itemId) it.copy(checked = checked) else it })
        })
    }

    suspend fun closeList() {
        val list = current.value.list ?: return
        if (current.value.closing) return
        current.update { it.copy(closing = true) }
        attempt(onFailure = { say("Pas de réponse : vérifiez la liste avant de recommencer.") }) { api ->
            val left = api.closeList(list.listId);
            { state: GastonState -> state.copy(list = left, notice = Notice("Liste clôturée", left.changeId?.let(Undo::Change))) }
        }
        current.update { it.copy(closing = false) }
    }

    suspend fun undo() {
        val undo = current.value.notice?.undo ?: return
        dismissNotice()
        when (undo) {
            is Undo.Tick -> tick(undo.itemId, undo.checked, undoing = true)
            is Undo.Meals -> swapMeals(undo.first, undo.second, undoing = true)
            is Undo.Proposed -> current.value.proposals.firstOrNull { it.proposalId == undo.proposalId }
                ?.let { swapProposed(it, undo.first, undo.second, undoing = true) }
            is Undo.Change -> {
                val done = attempt(
                    onFailure = { say("Pas de réponse : rien n’est peut-être annulé.") },
                    onRefusal = { say("Trop tard : quelque chose a changé depuis.") },
                ) { api ->
                    api.undo(undo.changeId);
                    { state: GastonState -> state }
                }
                if (done) refresh()
            }
        }
    }

    /** [kept] holds the ticked lines of a receipt. */
    suspend fun confirm(proposal: Proposal, slot: MealSlot? = null, kept: Set<Int>? = null) =
        decide(proposal, kept?.let { "${added(it.size)} à la maison" } ?: confirmedText(proposal), accepted = true) {
            it.confirm(proposal.proposalId, slot?.wire, kept?.sorted())
        }

    suspend fun reject(proposal: Proposal) = decide(proposal, "Proposition écartée") { it.reject(proposal.proposalId) }

    private suspend fun decide(proposal: Proposal, done: String, accepted: Boolean = false, send: (GastonApi) -> Unit) {
        if (current.value.deciding != null) return
        current.update { it.copy(deciding = proposal.proposalId) }
        var answered = true
        attempt(
            onFailure = {
                answered = false
                say("Pas de réponse : votre choix n’est peut-être pas enregistré. Vérifiez avant de recommencer.")
            },
            onRefusal = { say("Cette proposition a changé entre-temps.") },
        ) { api ->
            send(api);
            { state: GastonState -> state.copy(proposals = state.proposals.filter { it.proposalId != proposal.proposalId },
                chat = state.chat.decided(proposal.proposalId, accepted), notice = Notice(done, toShopping = accepted && weekPlan(proposal) != null)) }
        }
        current.update { it.copy(deciding = null) }
        if (answered) refresh()
    }

    fun dismissNotice() = current.update { it.copy(notice = null) }

    internal fun say(text: String) = current.update { it.copy(notice = Notice(text)) }

    /** One call, off the main thread, then its result on the state. A token no longer accepted ends the session. */
    internal suspend fun attempt(
        onFailure: () -> Unit,
        onRefusal: (Int) -> Unit = { onFailure() },
        call: (GastonApi) -> (GastonState) -> GastonState,
    ): Boolean {
        val api = api ?: return false
        try {
            val change = withContext(io) { call(api) }
            if (this.api !== api) return false // signed out meanwhile
            current.update(change)
            return true
        } catch (refusal: RelayRefusal) {
            if (this.api !== api) return false
            if (refusal.code == 401) {
                tokens.forget()
                signedOut(SignInProblem.Refused)
            } else {
                onRefusal(refusal.code)
            }
        } catch (_: IOException) {
            if (this.api === api) onFailure()
        }
        return false
    }
}
