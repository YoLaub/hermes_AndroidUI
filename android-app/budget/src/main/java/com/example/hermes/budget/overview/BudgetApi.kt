package com.example.hermes.budget.overview

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request

enum class Scope(val wire: String) { All("all"), Checking("checking"), Savings("savings") }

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

/** The relay's Budget app API, with the budget token. It never sees the WebUI cookie. */
class BudgetApi(private val relayUrl: String, private val token: String, transport: Interceptor? = null) {
    class TokenRejected : IOException("budget token rejected")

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

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            when {
                response.code == 401 -> throw TokenRejected()
                !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                else -> body
            }
        }
    }
}
