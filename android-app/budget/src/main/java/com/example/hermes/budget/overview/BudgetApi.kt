package com.example.hermes.budget.overview

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

enum class Scope(val wire: String) { All("all"), Checking("checking"), Savings("savings") }

/** Which transactions of a month to list: all of them, one category's, or the unclassified ones. */
sealed interface TxnFilter {
    data object All : TxnFilter
    data object Unclassified : TxnFilter
    data class Category(val id: String) : TxnFilter
}

@Serializable
data class Txn(
    val id: String,
    val date: String,
    val amount: Long,
    val label: String,
    @SerialName("category_id") val categoryId: String? = null,
    val kind: String = "normal",
    val status: String = "ok",
    @SerialName("review_hint") val reviewHint: String? = null,
)

@Serializable
data class CategorySpend(
    @SerialName("category_id") val categoryId: String? = null,
    val name: String? = null,
    val color: String? = null,
    val amount: Long,
    @SerialName("monthly_budget") val monthlyBudget: Long? = null,
    /** For a group: its categories this month, its own direct spending under its own name. */
    val children: List<CategorySpend> = emptyList(),
)

@Serializable
data class Point(val month: String, val balance: Long)

@Serializable
data class Goal(
    val id: String,
    val name: String,
    @SerialName("target_amount") val targetAmount: Long,
    @SerialName("saved_amount") val savedAmount: Long = 0,
    @SerialName("due_date") val dueDate: String? = null,
)

@Serializable
data class Category(
    val id: String,
    val name: String,
    val color: String,
    val description: String = "",
    @SerialName("monthly_budget") val monthlyBudget: Long? = null,
    @SerialName("archived") val archivedFlag: Int = 0,
    /** The group it belongs to (itself a category), one level deep; null at the top. */
    @SerialName("parent_id") val parentId: String? = null,
) {
    val archived: Boolean get() = archivedFlag != 0
}

@Serializable
data class Impact(val rows: Int, val from: String? = null, val to: String? = null, val amount: Long = 0)

/** A write frozen on the relay until the user validates or rejects it (GET /api/budget/pending). */
@Serializable
data class PendingValidation(
    val id: String,
    val tool: String,
    val actor: String,
    val impact: Impact,
    val question: String = "",
    @SerialName("created_at") val createdAt: String,
    @SerialName("expires_at") val expiresAt: String,
)

/** One group of changes, for a receipt (GET /api/budget/changes). counts: entity -> insert/update/delete -> rows. */
@Serializable
data class ChangeGroup(
    @SerialName("change_group_id") val changeGroupId: String,
    val actor: String,
    @SerialName("created_at") val createdAt: String,
    val undone: Boolean,
    val counts: Map<String, Map<String, Int>> = emptyMap(),
    val amount: Long = 0,
)

@Serializable
data class ForecastPoint(val date: String, val balance: Long)

@Serializable
data class Upcoming(val date: String, val label: String, val amount: Long)

/** GET /api/budget/forecast (spec §6): day-by-day balance from today, low point, overdraft, next recurring items. */
@Serializable
data class Forecast(
    val scope: String,
    val today: String,
    val days: Int,
    val series: List<ForecastPoint>,
    @SerialName("end_balance") val endBalance: Long,
    @SerialName("low_point") val lowPoint: ForecastPoint,
    val overdraft: Boolean,
    @SerialName("daily_variable_spend") val dailyVariableSpend: Long,
    val upcoming: List<Upcoming> = emptyList(),
    val goals: List<Goal> = emptyList(),
)

/** GET /api/budget/summary (spec §6). Savings-only fields are null in the other scopes, and categories in savings. */
@Serializable
data class Summary(
    val month: String,
    val scope: String,
    val balance: Long,
    val income: Long,
    val expenses: Long,
    val net: Long,
    @SerialName("internal_transfers") val internalTransfers: Long = 0,
    @SerialName("transaction_count") val transactionCount: Int = 0,
    val latest: List<Txn> = emptyList(),
    val categories: List<CategorySpend>? = null,
    val deposits: Long? = null,
    val withdrawals: Long? = null,
    val interest: Long? = null,
    @SerialName("balance_curve") val balanceCurve: List<Point>? = null,
    val goals: List<Goal>? = null,
)

@Serializable
data class AccountBalance(val id: String, val name: String, val type: String, val balance: Long)

@Serializable
data class ReviewForecast(val days: Int, @SerialName("low_point") val lowPoint: ForecastPoint, val overdraft: Boolean)

/** The figures of a review, computed by the relay when Mario publishes it (never copied by him). */
@Serializable
data class ReviewFigures(
    val balances: List<AccountBalance> = emptyList(),
    val income: Long = 0,
    val expenses: Long = 0,
    val net: Long = 0,
    @SerialName("to_review") val toReview: Int = 0,
    @SerialName("previous_net") val previousNet: Long? = null,
    val forecast: ReviewForecast? = null,
)

/** One of Mario's comments in a review: a short text, with an amount or a date when it has one. */
@Serializable
data class ReviewItem(val text: String, val amount: Long? = null, val date: String? = null)

/** Mario's fortnightly review (GET /api/budget/reviews, spec §4 review). */
@Serializable
data class Review(
    val id: String,
    @SerialName("period_start") val periodStart: String,
    @SerialName("period_end") val periodEnd: String,
    val status: String,
    val headline: String,
    @SerialName("created_at") val createdAt: String,
    val figures: ReviewFigures,
    val watch: List<ReviewItem> = emptyList(),
    val todo: List<ReviewItem> = emptyList(),
    val upcoming: List<ReviewItem> = emptyList(),
    val pending: List<ReviewItem> = emptyList(),
) {
    val provisional: Boolean get() = status == "provisional"
}

/** The relay's Budget app API, with the budget token. It never sees the WebUI cookie. */
/** A bank account the relay fetches from (GET /api/budget/bank/links); the bank session never reaches the app. */
@Serializable
data class BankLink(
    val id: String,
    val aspsp: String,
    @SerialName("account_id") val accountId: String,
    @SerialName("valid_until") val validUntil: String,
    val status: String = "active",
    @SerialName("last_fetch_at") val lastFetchAt: String? = null,
    @SerialName("last_error") val lastError: String? = null,
    @SerialName("balance_gap") val balanceGap: Long? = null,
) {
    val expired: Boolean get() = status == "expired"
}

class BudgetApi(private val relayUrl: String, private val token: String, transport: Interceptor? = null) {
    class TokenRejected : IOException("budget token rejected")

    /** The relay refused a write with one of the spec's codes (BUDGET_NOT_FOUND, BUDGET_UNDO_REFUSED...). */
    class Refused(val code: String, message: String, val confirmationId: String? = null, val impact: Impact? = null) :
        IOException("$code: $message")

    @Serializable
    private data class CategoryList(val categories: List<Category> = emptyList())

    @Serializable
    data class WriteReceipt(
        @SerialName("change_group_id") val changeGroupId: String? = null,
        val rows: Int = 0,
        /** The written row, for a single write (a created category's id). */
        val id: String? = null,
    )

    @Serializable
    private data class TxnList(val transactions: List<Txn> = emptyList())

    @Serializable
    private data class ReviewList(val reviews: List<Review> = emptyList())

    @Serializable
    private data class PendingList(val pending: List<PendingValidation> = emptyList())

    @Serializable
    private data class ChangeList(val changes: List<ChangeGroup> = emptyList())

    @Serializable
    private data class BankLinkList(val links: List<BankLink> = emptyList())

    @Serializable
    private data class BankName(val name: String)

    @Serializable
    private data class BankList(val banks: List<BankName> = emptyList())

    @Serializable
    private data class AuthUrl(@SerialName("auth_url") val authUrl: String)

    @Serializable
    private data class ErrorBody(
        @SerialName("error_code") val errorCode: String = "",
        val message: String = "",
        @SerialName("confirmation_id") val confirmationId: String? = null,
        val impact: Impact? = null,
    )

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val http = OkHttpClient.Builder()
        .apply { transport?.let(::addInterceptor) }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun summary(month: Month, scope: Scope): Summary {
        val url = "$relayUrl/api/budget/summary".toHttpUrl().newBuilder()
            .addQueryParameter("month", month.toString()).addQueryParameter("scope", scope.wire).build()
        return json.decodeFromString(Summary.serializer(), get(url.toString()))
    }

    /** The month's transactions of a scope, most recent first (the relay caps a page at 500). */
    suspend fun transactions(month: Month, scope: Scope, filter: TxnFilter): List<Txn> {
        val url = "$relayUrl/api/budget/transactions".toHttpUrl().newBuilder()
            .addQueryParameter("month", month.toString()).addQueryParameter("scope", scope.wire)
            .addQueryParameter("limit", "500")
            .apply {
                when (filter) {
                    TxnFilter.All -> Unit
                    TxnFilter.Unclassified -> addQueryParameter("uncategorized", "true")
                    is TxnFilter.Category -> addQueryParameter("category", filter.id)
                }
            }.build()
        return json.decodeFromString(TxnList.serializer(), get(url.toString())).transactions
    }

    suspend fun forecast(days: Int, scope: Scope = Scope.Checking): Forecast {
        val url = "$relayUrl/api/budget/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("days", days.toString()).addQueryParameter("scope", scope.wire).build()
        return json.decodeFromString(Forecast.serializer(), get(url.toString()))
    }

    /** Mario's reviews, newest first. */
    suspend fun reviews(limit: Int = 12): List<Review> {
        val url = "$relayUrl/api/budget/reviews".toHttpUrl().newBuilder()
            .addQueryParameter("limit", limit.toString()).build()
        return json.decodeFromString(ReviewList.serializer(), get(url.toString())).reviews
    }

    suspend fun pending(): List<PendingValidation> =
        json.decodeFromString(PendingList.serializer(), get("$relayUrl/api/budget/pending")).pending

    suspend fun changes(since: String): List<ChangeGroup> {
        val url = "$relayUrl/api/budget/changes".toHttpUrl().newBuilder().addQueryParameter("since", since).build()
        return json.decodeFromString(ChangeList.serializer(), get(url.toString())).changes
    }

    /** Runs a frozen write the user validated; it keeps the author that asked for it. */
    suspend fun confirm(id: String): WriteReceipt =
        json.decodeFromString(WriteReceipt.serializer(), post("$relayUrl/api/budget/confirmations/$id"))

    suspend fun reject(id: String) {
        post("$relayUrl/api/budget/pending/$id/reject")
    }

    suspend fun undo(changeGroupId: String) {
        post("$relayUrl/api/budget/undo/$changeGroupId")
    }

    suspend fun categories(): List<Category> =
        json.decodeFromString(CategoryList.serializer(), get("$relayUrl/api/budget/categories")).categories

    /** Category configuration, the app's only direct write (actor user on the relay). */
    suspend fun createCategory(fields: Map<String, Any?>): WriteReceipt =
        json.decodeFromString(WriteReceipt.serializer(), send(write("$relayUrl/api/budget/categories", "POST", fields)))

    suspend fun updateCategory(id: String, fields: Map<String, Any?>): WriteReceipt =
        json.decodeFromString(WriteReceipt.serializer(), send(write("$relayUrl/api/budget/categories/$id", "PATCH", fields)))

    /** Files one transaction under a category (the app's only write on a transaction, actor user, undoable). */
    suspend fun classify(transactionId: String, categoryId: String): WriteReceipt = json.decodeFromString(
        WriteReceipt.serializer(),
        send(write("$relayUrl/api/budget/transactions/$transactionId/category", "POST", mapOf("category_id" to categoryId))),
    )

    /** Marks a transfer between the household's own accounts: no category, out of income and spending. */
    suspend fun markInternalTransfer(transactionId: String): WriteReceipt = json.decodeFromString(
        WriteReceipt.serializer(), post("$relayUrl/api/budget/transactions/$transactionId/internal-transfer"),
    )

    /** Runs directly up to 10 transactions; above, throws [Refused] with the confirmation to show. */
    suspend fun mergeCategories(sources: List<String>, target: String): WriteReceipt = json.decodeFromString(
        WriteReceipt.serializer(),
        send(write("$relayUrl/api/budget/categories/merge", "POST", mapOf("source_ids" to sources, "target_id" to target))),
    )

    suspend fun bankLinks(): List<BankLink> =
        json.decodeFromString(BankLinkList.serializer(), get("$relayUrl/api/budget/bank/links")).links

    /** The French banks the relay can link, by their exact name. */
    suspend fun banks(): List<String> =
        json.decodeFromString(BankList.serializer(), get("$relayUrl/api/budget/bank/banks")).banks.map { it.name }

    /** The bank page where the holder approves; the bank then sends them back to the relay. */
    suspend fun startBankLink(bank: String): String = json.decodeFromString(
        AuthUrl.serializer(), send(write("$relayUrl/api/budget/bank/links", "POST", mapOf("aspsp" to bank))),
    ).authUrl

    suspend fun unlinkBank(id: String) {
        send(Request.Builder().url("$relayUrl/api/budget/bank/links/$id").header("Authorization", "Bearer $token")
            .delete().build())
    }

    private fun write(url: String, method: String, fields: Map<String, Any?>): Request {
        val body = JsonObject(fields.mapValues { (_, value) -> toJson(value) }).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        return Request.Builder().url(url).header("Authorization", "Bearer $token").method(method, body).build()
    }

    private fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map(::toJson))
        else -> throw IllegalArgumentException("unsupported JSON value ${value::class.simpleName}")
    }

    private suspend fun get(url: String): String =
        send(Request.Builder().url(url).header("Authorization", "Bearer $token").get().build())

    private suspend fun post(url: String): String = send(
        Request.Builder().url(url).header("Authorization", "Bearer $token")
            .post(ByteArray(0).toRequestBody(null)).build()
    )

    private suspend fun send(request: Request): String = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            when {
                response.code == 401 -> throw TokenRejected()
                !response.isSuccessful -> {
                    val error = runCatching { json.decodeFromString(ErrorBody.serializer(), body) }.getOrNull()
                    if (error != null && error.errorCode.isNotEmpty()) {
                        throw Refused(error.errorCode, error.message, error.confirmationId, error.impact)
                    }
                    throw IOException("HTTP ${response.code}")
                }
                else -> body
            }
        }
    }
}
