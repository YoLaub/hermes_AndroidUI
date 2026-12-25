package store.johnworld.famille

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import store.johnworld.famille.relay.Ingredient
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.relay.Recipe
import store.johnworld.famille.relay.ShoppingSuggestion
import store.johnworld.famille.relay.WeekMeal

private const val LUNCH = "déjeuner"
private val shortDay = DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH)
private val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)

fun dayText(day: LocalDate): String = day.format(dayFormat).replaceFirstChar { it.titlecase(Locale.FRENCH) }

/** The meal to show today: lunch until 14:00, then dinner; the only one there is otherwise. */
fun nextMeal(meals: List<WeekMeal>, now: LocalDateTime): WeekMeal? {
    val today = meals.filter { it.date == now.toLocalDate().toString() }
    val (lunch, others) = today.partition { it.mealType == LUNCH }
    return if (now.hour < 14) lunch.firstOrNull() ?: others.firstOrNull() else others.firstOrNull()
}

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull
private fun Proposal.itemLabels() = (details["items"] as? JsonArray)?.mapNotNull { line ->
    line.obj()?.let { if (it["status"] != null) stockLine(it) else it.article() }
}.orEmpty()

private fun JsonObject.article(): String = listOfNotNull(this["label"].text(), this["quantity_text"].text()).joinToString(" · ")

/** What a list or a receipt names, with its quantity. */
fun articles(proposal: Proposal): List<Pair<String, String?>> = (proposal.details["items"] as? JsonArray).orEmpty()
    .mapNotNull { line -> line.obj()?.let { item -> item["label"].text()?.let { it to item["quantity_text"].text() } } }

fun isShoppingList(proposal: Proposal): Boolean =
    proposal.details["type"].text() == "shopping_list" && "meal_plan" !in proposal.details

/** The lines of a receipt, in the relay's order: their positions are what the parent ticks. Null for anything else. */
fun ticketLines(proposal: Proposal): List<TicketLine>? {
    if (proposal.details["type"].text() != "receipt_purchase_batch") return null
    return (proposal.details["items"] as? JsonArray).orEmpty().map { line ->
        val item = line.obj()
        TicketLine(item?.get("label").text().orEmpty(), item?.get("quantity_text").text(), item?.get("needs_review").text() != "false")
    }
}

private val lenient = Json { ignoreUnknownKeys = true; isLenient = true } // a proposal may write 400 where the book writes "400"

/** The recipe a proposal carries; null when there is none, or when it cannot be read. */
fun dishOf(proposal: Proposal): Dish? = proposal.details["recipe"]?.let {
    runCatching { Dish(lenient.decodeFromJsonElement<Recipe>(it)) }.getOrNull()
}

fun proposedSlot(proposal: Proposal): MealSlot? = proposal.details["menu_slot"].obj()?.let { slot ->
    val date = slot["date"].text()?.takeIf { runCatching { LocalDate.parse(it) }.isSuccess } ?: return null
    MealSlot(date, slot["meal_type"].text() ?: return null)
}

/** A proposed week, or null for any other proposal. */
fun weekPlan(proposal: Proposal): WeekPlan? {
    val meals = proposal.details["meal_plan"]?.let { runCatching { lenient.decodeFromJsonElement<List<WeekMeal>>(it) }.getOrNull() }
    val first = meals?.mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }?.minOrNull() ?: return null
    return WeekPlan(mondayOf(first), meals, proposal.itemLabels())
}

/** The relay titles every dish the same way, so the dish or the week names itself. */
fun proposalTitle(proposal: Proposal): String =
    weekPlan(proposal)?.let { "Semaine du ${dayAndMonth(it.week)}" } ?: ticketLines(proposal)?.let { "Ticket de caisse" } ?: dishOf(proposal)?.name
        ?: proposal.effect.takeUnless { it.startsWith("Retenir la proposition") } ?: ownTitle(proposal) ?: proposal.effect

private fun ownTitle(proposal: Proposal): String? = when (proposal.details["type"].text()) {
    "report_stock" -> stockLine(proposal.details)
    "report_stock_batch" -> "État de ${count(proposal.itemLabels().size, "produit")}"
    else -> proposal.details["title"].text()
}

private fun stockLine(item: JsonObject): String? {
    val label = item["label"].text()?.replaceFirstChar(Char::uppercase) ?: return null
    return label + when (item["status"].text()) {
        "out" -> " : il n’y en a plus"
        "low" -> " : il en reste peu"
        "use_soon" -> " : à utiliser bientôt"
        "estimated" -> " : il doit en rester"
        "confirmed" -> " : il y en a"
        else -> ""
    }
}

/** The line under a proposal's title, when its details say more than the title. */
fun proposalText(proposal: Proposal): String? {
    weekPlan(proposal)?.let { return "${it.meals.size} repas et ${count(it.articles.size, "article")} de courses à relire." }
    ticketLines(proposal)?.let { lines ->
        val doubtful = lines.count { it.doubtful }
        return "${count(lines.size, "article")} ${if (lines.size > 1) "reconnus" else "reconnu"}${if (doubtful > 0) ", dont $doubtful à vérifier" else ""}."
    }
    val slot = proposedSlot(proposal)?.let { "${dayText(LocalDate.parse(it.date))}, ${it.mealType}" }
    val duration = dishOf(proposal)?.sheet?.durationTotal?.let(::durationText)?.ifEmpty { null }
    return listOfNotNull(slot, duration).joinToString(" · ").ifEmpty { proposal.itemLabels().joinToString(", ") }.ifEmpty { null }
}

fun confirmedText(proposal: Proposal): String = weekPlan(proposal)
    ?.let { "Semaine validée, ${count(it.articles.size, "article")} dans vos courses" }
    ?: if (isShoppingList(proposal)) "${added(articles(proposal).size)} à vos courses" else "C’est validé"

fun added(number: Int): String = "${count(number, "article")} ${if (number > 1) "ajoutés" else "ajouté"}"

/** Some older recipes hold a bare number: it is in minutes. */
fun durationText(written: String): String = written.trim().let { if (it.isNotEmpty() && it.all(Char::isDigit)) "$it min" else it }

fun count(number: Int, word: String): String = "$number $word${if (number > 1) "s" else ""}"

/**
 * Whether one tap is enough to decide. A whole week, a receipt whose lines are to be ticked and a recipe without a day
 * need to be read first, on their own page.
 */
fun decidableHere(proposal: Proposal): Boolean {
    val type = proposal.details["type"].text()
    return when {
        "meal_plan" in proposal.details -> false // a week carries its shopping list, under the same type
        "recipe" in proposal.details -> proposedSlot(proposal) != null
        else -> type in setOf("shopping_list", "report_stock", "report_stock_batch")
    }
}

private val marks = Regex("\\p{M}+")
internal fun plain(text: String) =
    Normalizer.normalize(text.lowercase(Locale.FRENCH).replace("œ", "oe"), Normalizer.Form.NFD).replace(marks, "").trim()

/** Known articles matching what is being typed: those starting with it first, then those containing such a word. */
fun suggestionsFor(typed: String, known: List<ShoppingSuggestion>, limit: Int = 4): List<ShoppingSuggestion> {
    val wanted = plain(typed)
    if (wanted.isEmpty()) return emptyList()
    val (starting, others) = known.partition { plain(it.label).startsWith(wanted) }
    return (starting + others.filter { s -> plain(s.label).split(' ', '-', '\'', '’').any { it.startsWith(wanted) } }).take(limit)
}

fun dayAndMonth(day: LocalDate): String = day.format(shortDay)

/** "21 – 27 décembre", "28 décembre – 3 janvier". */
fun weekTitle(monday: LocalDate): String {
    val sunday = monday.plusDays(6)
    val start = if (sunday.month == monday.month) monday.dayOfMonth.toString() else dayAndMonth(monday)
    return "$start – ${dayAndMonth(sunday)}"
}

fun weekDistance(monday: LocalDate, today: LocalDate): String {
    val weeks = ChronoUnit.WEEKS.between(mondayOf(today), monday).toInt()
    return when {
        weeks == 0 -> "Semaine en cours"
        weeks > 0 -> "Dans ${count(weeks, "semaine")}"
        else -> "Il y a ${count(-weeks, "semaine")}"
    }
}

private val number = Regex("(\\d+)(?:[.,](\\d+))?")
private val fraction = Regex("(\\d+)\\s*/\\s*([1-9]\\d*)")

/** A quantity for other portions. What is not a plain number ("une pincée", "2 à 3") is left as written. */
fun scaled(quantity: String, from: Int, to: Int): String {
    val text = quantity.trim()
    if (from == to || from <= 0) return text
    val value = fraction.matchEntire(text)?.let { it.groupValues[1].toDouble() / it.groupValues[2].toDouble() }
        ?: number.matchEntire(text)?.let { text.replace(',', '.').toDouble() } ?: return text
    return BigDecimal(value * to / from).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',')
}

fun Ingredient.amount(from: Int = 1, to: Int = 1): String = "${scaled(quantity, from, to)} $unit".trim()
