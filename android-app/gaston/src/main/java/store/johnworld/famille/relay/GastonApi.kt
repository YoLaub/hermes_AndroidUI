package store.johnworld.famille.relay

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class Ingredient(val name: String, val quantity: String = "", val unit: String = "", val note: String = "")

@Serializable
data class TechnicalSheet(
    val portions: Int = 4,
    @SerialName("duration_total") val durationTotal: String = "",
    val difficulty: String = "",
    @SerialName("essential_equipment") val equipment: List<String> = emptyList(),
    val ingredients: List<Ingredient> = emptyList(),
    val preparation: List<String> = emptyList(),
    @SerialName("attention_points") val attentionPoints: String = "",
    /** One entry per step when the recipe carries them; the app reads the step's text otherwise. */
    @SerialName("step_details") val stepDetails: List<StepDetail>? = null,
)

@Serializable
data class StepDetail(val ingredients: List<String> = emptyList(), val equipment: List<String> = emptyList(), @SerialName("timer_seconds") val timerSeconds: Int? = null)

@Serializable
data class Planning(
    @SerialName("preparation_active") val preparationActive: String = "",
    @SerialName("cooking_or_waiting") val cookingOrWaiting: String = "",
    @SerialName("duration_total") val durationTotal: String = "",
    val difficulty: String = "",
    @SerialName("essential_equipment") val equipment: List<String> = emptyList(),
)

/** A recipe of the family's book, Gaston's draft of one, or the recipe of a proposal: the same fields everywhere. */
@Serializable
data class Recipe(
    @SerialName("recipe_id") val recipeId: String = "",
    val name: String,
    val categories: List<String> = emptyList(),
    val portions: Int = 4,
    val planning: Planning = Planning(),
    val ingredients: List<Ingredient> = emptyList(),
    val preparation: List<String> = emptyList(),
    @SerialName("attention_points") val attentionPoints: String = "",
    val revision: Int = 1,
    @SerialName("drawing_id") val drawingId: String? = null,
    @SerialName("estimated_fields") val estimatedFields: List<String> = emptyList(),
)

/** Something at home. The relay keeps names in lower case. */
@Serializable
data class StockItem(
    @SerialName("item_id") val itemId: String,
    val label: String,
    val location: String,
    val status: String,
    @SerialName("quantity_text") val quantityText: String? = null,
) {
    val name: String get() = label.replaceFirstChar(Char::uppercase)
}

@Serializable
private data class Inventory(val items: List<StockItem>)

/** What Gaston says in the conversation. [understood] is what he read in the parent's own words. */
@Serializable
data class GastonReply(val message: String, val proposal: Proposal? = null, val understood: List<String> = emptyList())

/** A week being prepared by Gaston, which takes minutes. */
@Serializable
data class PlanningJob(
    @SerialName("job_id") val jobId: String,
    val status: String,
    @SerialName("week_start") val weekStart: String,
)

@Serializable
data class WeekMeal(
    val date: String,
    @SerialName("meal_type") val mealType: String,
    @SerialName("recipe_name") val recipeName: String,
    @SerialName("technical_sheet") val sheet: TechnicalSheet? = null,
    @SerialName("drawing_id") val drawingId: String? = null,
)

@Serializable
data class Today(
    val meals: List<String> = emptyList(),
    val tasks: List<String> = emptyList(),
    val alerts: List<String> = emptyList(),
    @SerialName("week_meals") val weekMeals: List<WeekMeal> = emptyList(),
)

/** What Gaston suggests: nothing is applied until a parent confirms it. */
@Serializable
data class Proposal(
    @SerialName("proposal_id") val proposalId: String,
    val status: String,
    val effect: String,
    val details: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class ShoppingItem(
    @SerialName("item_id") val itemId: String,
    val label: String,
    @SerialName("quantity_text") val quantityText: String? = null,
    val aisle: String = "Autres",
    val checked: Boolean = false,
)

@Serializable
data class ShoppingList(
    @SerialName("list_id") val listId: String,
    val items: List<ShoppingItem> = emptyList(),
    /** Present on the answer of a gesture that can be undone. */
    @SerialName("change_id") val changeId: String? = null,
)

@Serializable
data class ShoppingSuggestion(val label: String, @SerialName("quantity_text") val quantityText: String? = null, val aisle: String)

@Serializable
private data class Product(val label: String)

@Serializable
private data class Drawing(val svg: String)

@Serializable
private data class Applied(@SerialName("change_id") val changeId: String)

/** The relay answered, but not what was hoped for. No answer at all is a plain IOException. */
class RelayRefusal(val code: Int) : Exception("relay answered $code")

/** The relay's /api/gaston, with one parent's token. Every call blocks: run it off the main thread. */
class GastonApi(private val relayUrl: String, private val token: String, private val http: OkHttpClient = sharedClient) {
    fun today(): Today = read("today")

    fun proposals(): List<Proposal> = read("proposals")

    /** [slot] places a recipe that came without a day; [kept] names the lines of a receipt to add, by position. */
    fun confirm(proposalId: String, slot: Pair<String, String>? = null, kept: List<Int>? = null) {
        val choice = when {
            slot != null -> mapOf("menu_slot" to JsonObject(slot(slot) + ("timezone" to JsonPrimitive("Europe/Paris"))))
            kept != null -> mapOf("kept_items" to JsonArray(kept.map(::JsonPrimitive)))
            else -> null
        }
        send("POST", "proposals/$proposalId/confirm", choice?.let { JsonObject(it).toString() }.orEmpty())
    }

    /** What Gaston recognized on a receipt, or null when nothing could be read. The file goes under a neutral name. */
    fun readReceipt(file: ByteArray, mime: String): Proposal? {
        val name = "ticket." + when (mime) { "application/pdf" -> "pdf"; "image/png" -> "png"; else -> "jpg" }
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("file", name, file.toRequestBody(mime.toMediaType())).build()
        val answer = parse<JsonObject>(send("POST", "receipts/imports", form, client = patient))
        return if ("proposal_id" in answer) parse(answer.toString()) else null
    }

    fun productName(barcode: String): String = read<Product>("products/$barcode").label

    /** Gaston reads each message on its own; the relay keeps no conversation. */
    fun ask(message: String): GastonReply =
        parse(send("POST", "conversations/gaston/messages", body("message" to JsonPrimitive(message)), client = patient))

    fun reject(proposalId: String) { send("POST", "proposals/$proposalId/reject") }

    fun shoppingList(): ShoppingList? = read("shopping-lists/active")

    fun suggestions(): List<ShoppingSuggestion> = read("shopping-lists/suggestions")

    fun addItem(label: String, quantityText: String?, key: String): ShoppingList = parse(
        send("POST", "shopping-lists/active/items", body("label" to JsonPrimitive(label), "quantity_text" to quantityText?.let(::JsonPrimitive)), key)
    )

    fun setChecked(listId: String, itemId: String, checked: Boolean): ShoppingList =
        parse(send("PATCH", "shopping-lists/$listId/items/$itemId", body("checked" to JsonPrimitive(checked))))

    /** The checked items leave the list for the stock; the answer is what is left to buy. */
    fun closeList(listId: String): ShoppingList = parse(send("POST", "shopping-lists/$listId/complete"))

    fun undo(changeId: String) { send("POST", "undo/$changeId") }

    fun drawing(drawingId: String): String = read<Drawing>("dish-drawings/$drawingId").svg

    fun stock(): List<StockItem> = read<Inventory>("inventory").items

    /** Something is missing or nearly: the stock says so and the item joins the shopping list. */
    fun reportShortage(label: String, status: String, key: String): String = parse<Applied>(
        send("POST", "inventory/shortages", body("label" to JsonPrimitive(label), "status" to JsonPrimitive(status)), key)).changeId

    fun addStock(item: JsonObject): String = parse<Applied>(send("POST", "inventory", item.toString())).changeId

    fun changeStock(itemId: String, changes: JsonObject): String = parse<Applied>(send("PATCH", "inventory/$itemId", changes.toString())).changeId

    fun removeStock(itemId: String): String = parse<Applied>(send("DELETE", "inventory/$itemId")).changeId

    fun week(monday: String): List<WeekMeal> = read("menu/weeks/$monday")

    fun swapMeals(first: Pair<String, String>, second: Pair<String, String>) { send("POST", "menu/swaps", slots(first, second)) }

    fun swapProposed(proposalId: String, first: Pair<String, String>, second: Pair<String, String>): Proposal =
        parse(send("POST", "proposals/$proposalId/meal-plan-swaps", slots(first, second)))

    /** Gaston thinks for up to two minutes; the answer is a proposal, nothing changes on the menu. */
    fun anotherIdea(slot: Pair<String, String>) { send("POST", "menu/regenerations", slot(slot).toString(), client = patient) }

    fun putOnMenu(recipeId: String, slot: Pair<String, String>): String =
        parse<Applied>(send("POST", "menu/book-swaps", JsonObject(slot(slot) + ("recipe_id" to JsonPrimitive(recipeId))).toString())).changeId

    /** Without a week, the relay takes the first free one. */
    fun planWeek(monday: String?): PlanningJob =
        parse(send("POST", "weekly-planning-jobs", body("week_start" to monday?.let(::JsonPrimitive))))

    fun planInProgress(): PlanningJob? = read("weekly-planning-jobs/active")

    fun planningJob(jobId: String): PlanningJob = read("weekly-planning-jobs/$jobId")

    fun book(): List<Recipe> = read("recipe-book")

    fun draftRecipe(text: String): Recipe =
        parse(send("POST", "recipe-book/drafts", body("text" to JsonPrimitive(text)), client = patient))

    fun createRecipe(recipe: JsonObject, key: String): Recipe = parse(send("POST", "recipe-book", recipe.toString(), key))

    fun updateRecipe(recipeId: String, recipe: JsonObject): Recipe = parse(send("PUT", "recipe-book/$recipeId", recipe.toString()))

    fun deleteRecipe(recipeId: String): String = parse<Applied>(send("DELETE", "recipe-book/$recipeId")).changeId

    private fun slot(slot: Pair<String, String>) =
        JsonObject(mapOf("date" to JsonPrimitive(slot.first), "meal_type" to JsonPrimitive(slot.second)))

    private fun slots(first: Pair<String, String>, second: Pair<String, String>) =
        JsonObject(mapOf("first" to slot(first), "second" to slot(second))).toString()

    private inline fun <reified T> read(path: String): T = parse(send("GET", path))

    private inline fun <reified T> parse(text: String): T = try {
        json.decodeFromString<T>(text)
    } catch (error: SerializationException) {
        throw IOException("unreadable answer", error) // a captive portal, for instance: as good as no answer
    }

    private fun body(vararg fields: Pair<String, JsonPrimitive?>): String =
        JsonObject(fields.mapNotNull { (name, value) -> value?.let { name to it } }.toMap()).toString()

    private val patient by lazy { http.newBuilder().readTimeout(150, TimeUnit.SECONDS).build() }

    private fun send(method: String, path: String, body: String = "", key: String? = null, client: OkHttpClient = http): String =
        send(method, path, body.toRequestBody(jsonType), key, client)

    private fun send(method: String, path: String, body: RequestBody, key: String? = null, client: OkHttpClient): String {
        val request = Request.Builder().url("$relayUrl/api/gaston/$path").header("Authorization", "Bearer $token")
            .method(method, if (method == "GET") null else body)
        key?.let { request.header("Idempotency-Key", it) }
        return client.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw RelayRefusal(response.code)
            response.body!!.string()
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val jsonType = "application/json".toMediaType()

        /** No silent second try: a confirmation must never leave twice for one tap. No redirect: the token stays here. */
        val sharedClient: OkHttpClient = OkHttpClient.Builder().retryOnConnectionFailure(false)
            // The relay hangs up after 5 s of silence: let go first, or the next gesture is lost on a dead connection.
            .connectionPool(ConnectionPool(2, 3, TimeUnit.SECONDS))
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
}
