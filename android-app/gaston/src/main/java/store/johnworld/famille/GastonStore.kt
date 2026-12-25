package store.johnworld.famille

import java.io.IOException
import java.time.LocalDateTime
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import store.johnworld.famille.data.DraftStore
import store.johnworld.famille.data.KeptStore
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
    /** Not sent yet: taken off the queue. */
    data class Waited(val key: String) : Undo
}

/** The dark bar at the bottom: what just happened, and how to take it back. */
data class Notice(val text: String, val undo: Undo? = null, val toShopping: Boolean = false)

data class GastonState(
    val session: Session = Session.Starting,
    val today: Today? = null,
    val proposals: List<Proposal> = emptyList(),
    /** The list as the relay gave it; the screens show [list]. */
    val listRead: ShoppingList? = null,
    val suggestions: List<ShoppingSuggestion> = emptyList(),
    val drawings: Map<String, List<DrawnShape>> = emptyMap(),
    /** The last reading failed: what is on screen may be old. */
    val offline: Boolean = false,
    /** When the relay last answered, possibly before the app was opened. */
    val readAt: LocalDateTime? = null,
    /** The gestures the relay has not taken yet, oldest first. */
    val waiting: List<Waiting> = emptyList(),
    /** The proposal whose decision is on its way. */
    val deciding: String? = null,
    val closing: Boolean = false,
    val notice: Notice? = null,
    val meals: MealsState = MealsState(),
    val chat: ChatState = ChatState(),
    /** The stock as the relay gave it, null until it was read; the screens show [stock]. */
    val stockRead: List<StockItem>? = null,
    /** The receipt being read, or what came of it; null when there is none. */
    val ticket: TicketReading? = null,
    /** Gaston is making a shopping list. */
    val listAsked: Boolean = false,
) {
    val list: ShoppingList? = shownList(listRead, waiting, suggestions)
    val stock: List<StockItem>? = shownStock(stockRead, waiting)
}

/**
 * What the screens show and every gesture of the parent. Three small gestures wait for the network ([Waiting]). Every
 * other one is sent once: a decision that got no answer stays to be made (SPEC-gaston-hermes §6).
 */
class GastonStore(
    private val tokens: TokenStore,
    private val connect: (String) -> GastonApi,
    internal val scope: CoroutineScope,
    internal val drafts: DraftStore,
    private val phone: KeptStore,
    internal val io: CoroutineContext = Dispatchers.IO,
    internal val clock: () -> LocalDateTime = ::parisNow,
) {
    internal val current = MutableStateFlow(GastonState())
    val state: StateFlow<GastonState> = current.asStateFlow()

    private var api: GastonApi? = null
    private var ticksUnderWay = 0
    private var drawing: Job? = null
    private var retrying = false
    private var sending = false

    suspend fun start() {
        val token = tokens.read()
        if (token == null) {
            current.value = GastonState(session = Session.SignedOut())
            keepOnPhone()
            return
        }
        api = connect(token)
        current.value = signedIn().with(phone.readKept())
        keepOnPhone()
        refresh()
    }

    /** Signing out, or a token no longer accepted, empties it. */
    private fun keepOnPhone() {
        scope.launch { current.map { it.kept(mondayOf(clock().toLocalDate())) }.distinctUntilChanged().collect(phone::keep) }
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
        current.value = GastonState(session = Session.SignedOut(problem))
    }

    suspend fun refresh() {
        sendWaiting()
        val read = attempt(onFailure = { current.update { it.copy(offline = true) } }) { api ->
            val today = api.today()
            val proposals = api.proposals()
            val list = api.shoppingList()
            val suggestions = api.suggestions()
            val stock = api.stock();
            { state: GastonState ->
                // A tick on its way is newer than this reading.
                state.copy(today = today, proposals = proposals, listRead = if (ticksUnderWay == 0) list else state.listRead,
                    suggestions = suggestions, stockRead = stock, offline = false, readAt = clock())
            }
        }
        if (read) refreshMeals()
    }

    /** Called again and again while the relay is out of reach: one try at a time. */
    suspend fun retry() {
        if (retrying) return
        retrying = true
        try {
            refresh()
        } finally {
            retrying = false
        }
    }

    /** True when the gesture should join the queue at once, behind those that wait. */
    internal val mustWait get() = current.value.offline || current.value.waiting.isNotEmpty()

    /** Shown at once; sent now if the network is back, at the next try otherwise. */
    internal fun putAside(gesture: Waiting, text: String?) {
        current.update {
            it.copy(waiting = it.waiting.plusGesture(gesture),
                notice = text?.let { done -> Notice("$done. Envoi au retour du réseau.", Undo.Waited(gesture.key)) })
        }
        scope.launch { if (sendWaiting()) refresh() }
    }

    /** The relay did not take it, or its answer was lost: the same key makes sure it counts once. */
    internal fun unanswered(gesture: Waiting, text: String?) {
        current.update {
            it.copy(offline = true, waiting = it.waiting.plusGesture(gesture),
                notice = text?.let { done -> Notice("$done. Envoi au retour du réseau.", Undo.Waited(gesture.key)) })
        }
    }

    /** Oldest first, one at a time. True when something left. */
    internal suspend fun sendWaiting(): Boolean {
        if (sending) return false
        sending = true
        val late = current.value.waiting.filter { it.expired(clock()) }
        if (late.isNotEmpty()) {
            current.update { it.copy(waiting = it.waiting - late.toSet(), notice = Notice(lostText(late, "attendait depuis plus de 24 h"))) }
        }
        val refused = mutableListOf<Waiting>()
        var sent = false
        try {
            while (true) {
                val next = current.value.waiting.firstOrNull() ?: break
                var answered = true
                val taken = attempt(
                    onFailure = {
                        answered = false
                        current.update { it.copy(offline = true) }
                    },
                    onRefusal = { code ->
                        if (passing(code)) answered = false
                        else {
                            refused += next
                            current.update { state -> state.copy(waiting = state.waiting.filter { it.key != next.key }) }
                        }
                    },
                ) { api ->
                    val list = next.send(api) { current.value.waiting.dropped(next) };
                    { state: GastonState -> state.copy(listRead = if (ticksUnderWay == 0) list else state.listRead, waiting = state.waiting.without(next, list)) }
                }
                if (!answered || current.value.session != Session.SignedIn) break
                sent = sent || taken
            }
        } finally {
            sending = false
        }
        if (refused.isNotEmpty()) say(lostText(refused, "a changé entre-temps"))
        return sent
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

    /** True when the field can be emptied: the relay has it, or it waits. */
    suspend fun add(label: String, quantityText: String?): Boolean {
        val words = label.trim()
        if (words.isEmpty()) return false
        val gesture = Waiting.Add(newKey(), words, clock().toString(), quantityText)
        if (mustWait) {
            putAside(gesture, "$words : ajouté")
            return true
        }
        var kept = true
        attempt(
            onFailure = { unanswered(gesture, "$words : ajouté") },
            onRefusal = {
                if (passing(it)) unanswered(gesture, "$words : ajouté")
                else {
                    kept = false
                    say("« $words » ne peut pas être ajouté.")
                }
            },
        ) { api ->
            val list = api.addItem(words, quantityText, gesture.key);
            { state: GastonState -> state.copy(listRead = list, notice = Notice("$words : ajouté", list.changeId?.let(Undo::Change))) }
        }
        return kept
    }

    internal fun newKey() = UUID.randomUUID().toString()

    suspend fun setChecked(item: ShoppingItem, checked: Boolean) = tick(item.itemId, checked, undoing = false)

    private suspend fun tick(itemId: String, checked: Boolean, undoing: Boolean) {
        val list = current.value.list ?: return
        val label = list.items.firstOrNull { it.itemId == itemId }?.label ?: return
        val done = (if (checked) "$label : dans le panier" else "$label : à acheter").takeIf { !undoing }
        // Added while waiting: it has no id of the relay yet, so its own gesture carries the tick.
        if (current.value.waiting.any { it.key == itemId && it !is Waiting.Tick }) {
            current.update { state ->
                state.copy(notice = done?.let { Notice(it, Undo.Tick(itemId, !checked)) }, waiting = state.waiting.map {
                    when {
                        it.key != itemId -> it
                        it is Waiting.Add -> it.copy(checked = checked)
                        it is Waiting.Shortage -> it.copy(checked = checked)
                        else -> it
                    }
                })
            }
            return
        }
        val gesture = Waiting.Tick(newKey(), label, clock().toString(), list.listId, itemId, checked)
        if (mustWait) return putAside(gesture, done)
        show(itemId, checked)
        current.update { it.copy(notice = done?.let { text -> Notice(text, Undo.Tick(itemId, !checked)) }) }
        ticksUnderWay++
        try {
            val wait = {
                show(itemId, !checked)
                unanswered(gesture, done)
            }
            attempt(onFailure = wait, onRefusal = {
                if (passing(it)) wait()
                else {
                    show(itemId, !checked)
                    say("« $label » a changé entre-temps.")
                }
            }) { api ->
                val answer = api.setChecked(list.listId, itemId, checked);
                { state: GastonState -> if (ticksUnderWay == 1) state.copy(listRead = answer) else state }
            }
        } finally {
            ticksUnderWay--
        }
    }

    private fun show(itemId: String, checked: Boolean) = current.update { state ->
        state.copy(listRead = state.listRead?.let { list ->
            list.copy(items = list.items.map { if (it.itemId == itemId) it.copy(checked = checked) else it })
        })
    }

    suspend fun closeList() {
        if (current.value.closing) return
        sendWaiting()
        if (current.value.waiting.isNotEmpty()) return say("Des changements ne sont pas encore envoyés. Réessayez dans un instant.")
        val list = current.value.list ?: return
        current.update { it.copy(closing = true) }
        attempt(onFailure = { say("Pas de réponse : vérifiez la liste avant de recommencer.") }) { api ->
            val left = api.closeList(list.listId);
            { state: GastonState -> state.copy(listRead = left, notice = Notice("Liste clôturée", left.changeId?.let(Undo::Change))) }
        }
        current.update { it.copy(closing = false) }
    }

    suspend fun undo() {
        val undo = current.value.notice?.undo ?: return
        dismissNotice()
        when (undo) {
            is Undo.Tick -> tick(undo.itemId, undo.checked, undoing = true)
            is Undo.Waited -> cancelWaiting(undo.key)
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
