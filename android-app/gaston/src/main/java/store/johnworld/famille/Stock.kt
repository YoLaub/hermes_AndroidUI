package store.johnworld.famille

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import store.johnworld.famille.relay.GastonApi
import store.johnworld.famille.relay.StockItem

/** The four places of the house, in the order they are shown. */
val PLACES = listOf("frigo", "congélateur", "cellier", "maison")

/** What a parent can say of an item. "estimated" is not here: only a receipt estimates. */
val STATUSES = listOf("confirmed" to "En stock", "low" to "Presque fini", "out" to "Manque", "use_soon" to "À utiliser bientôt")

fun statusText(status: String): String = if (status == "estimated") "Estimé" else STATUSES.toMap()[status].orEmpty()

fun placeName(place: String): String = place.replaceFirstChar(Char::uppercase)

fun byPlace(stock: List<StockItem>): List<Pair<String, List<StockItem>>> =
    stock.groupBy { it.location }.toList().sortedBy { (place, _) -> PLACES.indexOf(place).let { if (it < 0) PLACES.size else it } }
        .map { (place, items) -> placeName(place) to items.sortedBy { plain(it.label) } }

fun runningOut(stock: List<StockItem>): Int = stock.count { it.status == "low" || it.status == "out" }

fun stockMatching(typed: String, stock: List<StockItem>): List<StockItem> {
    val words = plain(typed)
    return if (words.isEmpty()) emptyList() else stock.filter { words in plain(it.label) }.sortedBy { !plain(it.label).startsWith(words) }.take(5)
}

/** An item being added, or corrected when [item] is there. */
data class StockForm(val item: StockItem? = null, val name: String, val quantity: String = "", val location: String? = null) {
    constructor(item: StockItem) : this(item, item.name, item.quantityText.orEmpty(), item.location)

    val complete: Boolean get() = name.isNotBlank() && location != null

    /** Everything for a new item; only what changed for a known one. */
    fun toJson(): JsonObject {
        val quantity: JsonElement = quantity.trim().ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull
        val fields = linkedMapOf("label" to JsonPrimitive(name.trim()), "location" to JsonPrimitive(location), "quantity_text" to quantity)
        if (item == null) return JsonObject(fields + ("status" to JsonPrimitive("confirmed")))
        val known = mapOf("label" to JsonPrimitive(item.name), "location" to JsonPrimitive(item.location), "quantity_text" to (item.quantityText?.let(::JsonPrimitive) ?: JsonNull))
        return JsonObject(fields.filter { (field, value) -> known[field] != value })
    }
}

private const val STOCK_UNSURE = "Pas de réponse : vérifiez le stock avant de recommencer."
private const val STOCK_GONE = "Cet article n’est plus dans le stock."

private suspend fun GastonStore.stockGesture(done: String, refused: (Int) -> String = { STOCK_GONE }, call: (GastonApi) -> String): Boolean {
    val applied = attempt(onFailure = { say(STOCK_UNSURE) }, onRefusal = { say(refused(it)) }) { api ->
        val change = call(api);
        { state: GastonState -> state.copy(notice = Notice(done, Undo.Change(change))) }
    }
    if (applied) refresh()
    return applied
}

/** The relay finds a shortage by name; with the same name in two places, only the row itself is sure. */
fun keptOnce(item: StockItem, stock: List<StockItem>?): Boolean = stock.orEmpty().count { it.label == item.label } == 1

/** The parent's own word: it applies at once. What is missing or nearly also joins the shopping list. */
suspend fun GastonStore.setStatus(item: StockItem, status: String) {
    if (item.status == status) return
    if (keptOnce(item, state.value.stock) && (status == "out" || status == "low")) {
        val gesture = Waiting.Shortage(newKey(), item.name, clock().toString(), status)
        val done = "${item.name} : sur la liste de courses"
        if (mustWait) return putAside(gesture, done)
        val applied = attempt(onFailure = { unanswered(gesture, done) }, onRefusal = { if (passing(it)) unanswered(gesture, done) else say(STOCK_GONE) }) { api ->
            val change = api.reportShortage(item.name, status, gesture.key);
            { state: GastonState -> state.copy(notice = Notice(done, Undo.Change(change))) }
        }
        if (applied) refresh()
    } else {
        sendWaiting() // a shortage said earlier must not come after
        stockGesture("${item.name} : ${statusText(status).lowercase()}") { it.changeStock(item.itemId, JsonObject(mapOf("status" to JsonPrimitive(status)))) }
    }
}

/** True when the form can be closed. */
suspend fun GastonStore.saveStock(form: StockForm): Boolean {
    if (!form.complete) return false
    val changes = form.toJson()
    if (changes.isEmpty()) return true
    return stockGesture(if (form.item == null) "${form.name.trim()} : à la maison" else "${form.name.trim()} : modifié", refused = {
        when (it) {
            409 -> "Cet article est déjà noté à cet endroit."
            422 -> "Ce nom ou cette quantité n’est pas possible."
            else -> STOCK_GONE
        }
    }) { if (form.item == null) it.addStock(changes) else it.changeStock(form.item.itemId, changes) }
}

suspend fun GastonStore.removeStock(item: StockItem) { stockGesture("${item.name} : retiré du stock") { it.removeStock(item.itemId) } }
