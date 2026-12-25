package store.johnworld.famille

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import store.johnworld.famille.drawing.DrawnShape
import store.johnworld.famille.relay.GastonApi
import store.johnworld.famille.relay.Recipe
import store.johnworld.famille.relay.ShoppingItem
import store.johnworld.famille.relay.ShoppingList
import store.johnworld.famille.relay.ShoppingSuggestion
import store.johnworld.famille.relay.StockItem
import store.johnworld.famille.relay.Today
import store.johnworld.famille.relay.WeekMeal

/** How long a gesture may wait before it no longer means anything. */
private const val VALID_HOURS = 24L

/**
 * A parent's own gesture the relay has not taken yet. Only these three may wait: a decision on a proposal never does
 * (SPEC-gaston-hermes §9). The relay applies a [key] once, however often it is sent.
 */
@Serializable
sealed interface Waiting {
    val key: String
    val label: String
    /** When the parent did it, as [LocalDateTime] writes it. */
    val at: String

    /** [checked]: put in the basket while still waiting. */
    @Serializable @SerialName("add")
    data class Add(override val key: String, override val label: String, override val at: String,
        val quantityText: String? = null, val checked: Boolean = false) : Waiting

    @Serializable @SerialName("shortage")
    data class Shortage(override val key: String, override val label: String, override val at: String,
        val status: String, val checked: Boolean = false) : Waiting

    @Serializable @SerialName("tick")
    data class Tick(override val key: String, override val label: String, override val at: String,
        val listId: String, val itemId: String, val checked: Boolean) : Waiting
}

/** What stays on the phone between two openings: the last reading, and what waits. Never a proposal: it may be decided since. */
@Serializable
data class Kept(
    val today: Today? = null,
    val list: ShoppingList? = null,
    val suggestions: List<ShoppingSuggestion> = emptyList(),
    val stock: List<StockItem>? = null,
    val readAt: String? = null,
    val waiting: List<Waiting> = emptyList(),
    val book: List<Recipe>? = null,
    /** This week's menu and those after it, by their Monday. */
    val weeks: Map<String, List<WeekMeal>> = emptyMap(),
    val drawings: Map<String, List<DrawnShape>> = emptyMap(),
)

internal fun GastonState.kept(thisWeek: LocalDate): Kept? {
    if (session != Session.SignedIn || (readAt == null && waiting.isEmpty())) return null
    val weeks = meals.weeks.filterKeys { it >= thisWeek }
    val dishes = today?.weekMeals.orEmpty().map { it.drawingId } + weeks.values.flatten().map { it.drawingId } + meals.book.orEmpty().map { it.drawingId }
    return Kept(today, listRead, suggestions, stockRead, readAt?.toString(), waiting, meals.book, weeks.mapKeys { "${it.key}" },
        drawings.filter { (id, shapes) -> shapes.isNotEmpty() && id in dishes })
}

internal fun GastonState.with(kept: Kept?): GastonState = if (kept == null) this else copy(today = kept.today, listRead = kept.list,
    suggestions = kept.suggestions, stockRead = kept.stock, readAt = kept.readAt?.let(LocalDateTime::parse), waiting = kept.waiting,
    drawings = kept.drawings, meals = meals.copy(book = kept.book, weeks = kept.weeks.mapKeys { LocalDate.parse(it.key) }))

private fun same(one: String, other: String) = plain(one) == plain(other)

private val Waiting.putInBasket get() = (this as? Waiting.Add)?.checked ?: (this as? Waiting.Shortage)?.checked ?: false

/** The list as the parent left it: what was read, then what waits. */
fun shownList(read: ShoppingList?, waiting: List<Waiting>, known: List<ShoppingSuggestion>): ShoppingList? {
    if (waiting.isEmpty()) return read
    fun added(gesture: Waiting, quantity: String?) = ShoppingItem(gesture.key, gesture.label, quantity,
        known.firstOrNull { same(it.label, gesture.label) }?.aisle ?: "Autres", gesture.putInBasket)
    val items = waiting.fold(read?.items.orEmpty()) { items, gesture ->
        when (gesture) {
            is Waiting.Add -> items + added(gesture, gesture.quantityText)
            is Waiting.Shortage -> if (items.any { !it.checked && same(it.label, gesture.label) }) items else items + added(gesture, null)
            is Waiting.Tick -> items.map { if (it.itemId == gesture.itemId) it.copy(checked = gesture.checked) else it }
        }
    }
    return (read ?: ShoppingList("")).copy(items = items)
}

fun shownStock(read: List<StockItem>?, waiting: List<Waiting>): List<StockItem>? {
    val short = waiting.filterIsInstance<Waiting.Shortage>()
    return if (short.isEmpty()) read
    else read?.map { item -> short.lastOrNull { same(it.label, item.label) }?.let { item.copy(status = it.status) } ?: item }
}

/** A later word on the same item takes the place of the earlier one. */
internal fun List<Waiting>.plusGesture(gesture: Waiting): List<Waiting> = filterNot {
    when (gesture) {
        is Waiting.Add -> false
        is Waiting.Shortage -> it is Waiting.Shortage && same(it.label, gesture.label)
        is Waiting.Tick -> it is Waiting.Tick && it.itemId == gesture.itemId
    }
} + gesture

/** What was added while waiting now has the relay's own id: a tick made meanwhile is sent under it. */
internal fun List<Waiting>.without(sent: Waiting, answer: ShoppingList?): List<Waiting> = mapNotNull { now ->
    if (now.key != sent.key) return@mapNotNull now
    val item = if (now.putInBasket) answer?.items?.lastOrNull { !it.checked && same(it.label, now.label) } else null
    item?.let { Waiting.Tick(now.key, now.label, now.at, answer!!.listId, it.itemId, true) }
}

/** Sends it, and takes it back at once when the parent [cancelled] it meanwhile: a weak network makes a call last. */
internal fun Waiting.send(api: GastonApi, cancelled: () -> Boolean): ShoppingList? = when (this) {
    is Waiting.Add -> api.addItem(label, quantityText, key).let { list ->
        if (cancelled()) { list.changeId?.let(api::undo); api.shoppingList() } else list
    }
    is Waiting.Shortage -> { api.reportShortage(label, status, key).let { if (cancelled()) api.undo(it) }; api.shoppingList() }
    is Waiting.Tick -> api.setChecked(listId, itemId, checked).let { if (cancelled()) api.setChecked(listId, itemId, !checked) else it }
}

/** Neither there any more, nor replaced by a later word on the same item. */
internal fun List<Waiting>.dropped(gesture: Waiting) = none {
    it.key == gesture.key || (gesture is Waiting.Tick && it is Waiting.Tick && it.itemId == gesture.itemId) ||
        (gesture is Waiting.Shortage && it is Waiting.Shortage && same(it.label, gesture.label))
}

private fun Waiting.left(now: LocalDateTime): Duration = Duration.between(now, LocalDateTime.parse(at).plusHours(VALID_HOURS))

internal fun Waiting.expired(now: LocalDateTime) = left(now) <= Duration.ZERO

fun waitingText(gesture: Waiting): String = when (gesture) {
    is Waiting.Add -> "Ajout"
    is Waiting.Shortage -> if (gesture.status == "low") "Presque fini" else "Pénurie signalée"
    is Waiting.Tick -> if (gesture.checked) "Coché" else "Décoché"
} + " : ${gesture.label}"

fun expiryText(gesture: Waiting, now: LocalDateTime): String =
    gesture.left(now).toHours().let { if (it < 1) "Expire dans moins d’une heure" else "Expire dans $it h" }

fun parisNow(): LocalDateTime = LocalDateTime.now(ZoneId.of("Europe/Paris"))

fun ago(then: LocalDateTime, now: LocalDateTime): String {
    val passed = Duration.between(then, now)
    return when {
        passed.toMinutes() < 1 -> "à l’instant"
        passed.toHours() < 1 -> "il y a ${passed.toMinutes()} min"
        passed.toDays() < 1 -> "il y a ${passed.toHours()} h"
        else -> "il y a ${count(passed.toDays().toInt(), "jour")}"
    }
}

internal fun lostText(gestures: List<Waiting>, why: String): String =
    if (gestures.size == 1) "« ${gestures.single().label} » $why : pas envoyé."
    else "${gestures.size} changements pas envoyés : ${gestures.joinToString(", ") { it.label }}."

/** The relay is restarting, or asks to slow down: as good as no answer. */
internal fun passing(code: Int) = code >= 500 || code == 408 || code == 429

/** Takes back a gesture; one on its way is undone as soon as the relay answers. */
fun GastonStore.cancelWaiting(key: String) = current.update { state -> state.copy(waiting = state.waiting.filter { it.key != key }) }
