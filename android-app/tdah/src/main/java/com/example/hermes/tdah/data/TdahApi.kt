package com.example.hermes.tdah.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** One thing the person has to deal with: a task, a deadline, a thought or an idea (spec §4). */
@Serializable
data class Item(
    val id: String,
    val kind: String,
    val title: String,
    val note: String = "",
    @SerialName("due_at") val dueAt: String? = null,
    @SerialName("due_uncertain") val dueUncertainFlag: Int = 0,
    @SerialName("due_hint") val dueHint: String? = null,
    val state: String = "open",
    @SerialName("state_reason") val stateReason: String? = null,
    @SerialName("postponed_until") val postponedUntil: String? = null,
    @SerialName("delegated_to") val delegatedTo: String? = null,
    @SerialName("group_id") val groupId: String? = null,
) {
    val dueUncertain: Boolean get() = dueUncertainFlag != 0
}

@Serializable
data class NextAction(
    val id: String,
    val kind: String,
    val reason: String,
    @SerialName("chosen_by") val chosenBy: String,
    val item: Item? = null,
)

/** GET /api/tdah/home: what the Now screen shows. */
@Serializable
data class Home(
    @SerialName("next_action") val nextAction: NextAction? = null,
    @SerialName("to_triage") val toTriage: Int = 0,
    val deadlines: List<Item> = emptyList(),
    @SerialName("uncertain_deadlines") val uncertainDeadlines: List<Item> = emptyList(),
)

/**
 * One group of changes, for a receipt. counts: entity -> insert/update/delete -> rows; titles: items touched;
 * groups: names of the groups items were moved into.
 */
@Serializable
data class Change(
    @SerialName("change_group_id") val changeGroupId: String,
    val actor: String,
    @SerialName("created_at") val createdAt: String,
    val undone: Boolean,
    val counts: Map<String, Map<String, Int>> = emptyMap(),
    val titles: List<String> = emptyList(),
    val groups: List<String> = emptyList(),
)

/** A named group of items (spec §4); items point to it by group_id. */
@Serializable
data class Group(val id: String, val name: String)

/** The relay's TDAH app API, with the TDAH token. It never sees the WebUI cookie. */
class TdahApi(private val relayUrl: String, private val token: String, transport: Interceptor? = null) {
    class TokenRejected : IOException("tdah token rejected")

    /** The relay refused with one of the spec's codes (TDAH_NOT_FOUND, TDAH_UNDO_REFUSED, INVALID_ARGUMENTS). */
    class Refused(val code: String, message: String) : IOException("$code: $message")

    @Serializable
    data class WriteReceipt(@SerialName("change_group_id") val changeGroupId: String? = null, val rows: Int = 0)

    @Serializable
    private data class ItemList(val items: List<Item> = emptyList())

    @Serializable
    private data class GroupList(val groups: List<Group> = emptyList())

    @Serializable
    private data class ChangeList(val changes: List<Change> = emptyList())

    @Serializable
    private data class ErrorBody(@SerialName("error_code") val errorCode: String = "", val message: String = "")

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val http = OkHttpClient.Builder()
        .apply { transport?.let(::addInterceptor) }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun home(): Home = json.decodeFromString(Home.serializer(), get("$relayUrl/api/tdah/home"))

    suspend fun items(kind: String? = null, state: String? = null): List<Item> {
        val url = "$relayUrl/api/tdah/items".toHttpUrl().newBuilder()
            .apply { kind?.let { addQueryParameter("kind", it) }; state?.let { addQueryParameter("state", it) } }
            .build()
        return json.decodeFromString(ItemList.serializer(), get(url.toString())).items
    }

    suspend fun groups(): List<Group> =
        json.decodeFromString(GroupList.serializer(), get("$relayUrl/api/tdah/groups")).groups

    /** The person's own triage of an item (actor user on the relay, undoable). The reason is optional; delegating
     *  names who takes it. */
    suspend fun setState(itemId: String, state: String, reason: String?, postponedUntil: String? = null,
                         delegatedTo: String? = null): WriteReceipt {
        val fields = buildMap {
            put("state", JsonPrimitive(state))
            reason?.let { put("reason", JsonPrimitive(it)) }
            postponedUntil?.let { put("postponed_until", JsonPrimitive(it)) }
            delegatedTo?.let { put("delegated_to", JsonPrimitive(it)) }
        }
        val request = Request.Builder().url("$relayUrl/api/tdah/items/$itemId/state").auth()
            .post(JsonObject(fields).toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return json.decodeFromString(WriteReceipt.serializer(), send(request))
    }

    suspend fun changes(since: String): List<Change> {
        val url = "$relayUrl/api/tdah/changes".toHttpUrl().newBuilder().addQueryParameter("since", since).build()
        return json.decodeFromString(ChangeList.serializer(), get(url.toString())).changes
    }

    suspend fun undo(changeGroupId: String) {
        send(Request.Builder().url("$relayUrl/api/tdah/undo/$changeGroupId").auth()
            .post(ByteArray(0).toRequestBody(null)).build())
    }

    @Serializable
    private data class StoredPhoto(@SerialName("file_ref") val fileRef: String)

    /** Stores a photo drop's file on the relay (raw bytes) and returns its file_ref for the agent (issue #61). */
    suspend fun storePhoto(bytes: ByteArray, mime: String): String {
        val request = Request.Builder().url("$relayUrl/api/tdah/photos").auth()
            .post(bytes.toRequestBody(mime.toMediaType())).build()
        return json.decodeFromString(StoredPhoto.serializer(), send(request)).fileRef
    }

    private fun Request.Builder.auth(): Request.Builder = header("Authorization", "Bearer $token")

    private suspend fun get(url: String): String = send(Request.Builder().url(url).auth().get().build())

    private suspend fun send(request: Request): String = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            when {
                response.code == 401 -> throw TokenRejected()
                !response.isSuccessful -> {
                    val error = runCatching { json.decodeFromString(ErrorBody.serializer(), body) }.getOrNull()
                    if (error != null && error.errorCode.isNotEmpty()) throw Refused(error.errorCode, error.message)
                    throw IOException("HTTP ${response.code}")
                }
                else -> body
            }
        }
    }
}
