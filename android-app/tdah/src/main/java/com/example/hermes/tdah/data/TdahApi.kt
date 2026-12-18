package com.example.hermes.tdah.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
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
    /** Whole minutes it takes (1 to 480), only when plain or said by the person (spec §12.4); null otherwise. */
    @SerialName("duration_min") val durationMin: Int? = null,
    /** When the relay last changed it, as read: a gesture kept offline carries it (spec §12.4). */
    @SerialName("updated_at") val updatedAt: String? = null,
    /** When the person asked to be reminded (spec §4, §8.1): local wall-clock YYYY-MM-DDTHH:MM, or none. */
    @SerialName("remind_at") val remindAt: String? = null,
) {
    val dueUncertain: Boolean get() = dueUncertainFlag != 0
}

/** Something dropped by the person (spec §4): `new` while still to triage. */
@Serializable
data class Capture(val id: String, val status: String = "new", @SerialName("created_at") val createdAt: String = "")

/** An action that could come next instead, with the agent's stored reason (spec §12.4). */
@Serializable
data class Alternative(val item: Item, val reason: String)

@Serializable
data class NextAction(
    val id: String,
    val kind: String,
    val reason: String,
    @SerialName("chosen_by") val chosenBy: String,
    val item: Item? = null,
    /** Up to 3, stored by the agent with the next action; none from an older relay. A malformed one is skipped. */
    @Serializable(with = LenientAlternatives::class) val alternatives: List<Alternative> = emptyList(),
)

/** Alternatives read one by one: one that cannot be read is left out, so it never fails the whole of /home. */
object LenientAlternatives : KSerializer<List<Alternative>> {
    private val list = ListSerializer(Alternative.serializer())
    override val descriptor: SerialDescriptor = list.descriptor

    override fun deserialize(decoder: Decoder): List<Alternative> {
        val input = decoder as? JsonDecoder ?: return list.deserialize(decoder)
        val array = input.decodeJsonElement() as? JsonArray ?: return emptyList()
        return array.mapNotNull { runCatching { input.json.decodeFromJsonElement(Alternative.serializer(), it) }.getOrNull() }
    }

    override fun serialize(encoder: Encoder, value: List<Alternative>) = list.serialize(encoder, value)
}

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

/** One step of a real_world project's plan (spec §4, project_step): state todo or done. */
@Serializable
data class ProjectStep(val id: String, val title: String, val state: String = "todo", val position: Int = 0)

/** One capability granted to a mission (spec §12.3); [scope] is the JSON object as the relay keeps it, a string. */
@Serializable
data class Authorisation(
    val id: String,
    val capability: String,
    val scope: String = "{}",
    @SerialName("granted_at") val grantedAt: String? = null,
    @SerialName("revoked_at") val revokedAt: String? = null,
    val valid: Boolean = false,
)

/**
 * Delegated work on a digital project (spec §4). status: todo, running, needs_decision, blocked, done, failed;
 * [statusReason] says why; [resultVerified] is set by the person only; [hasDocument]: the relay holds its document.
 */
@Serializable
data class Mission(
    val id: String,
    @SerialName("project_id") val projectId: String? = null,
    val goal: String,
    val limits: String = "",
    val status: String = "needs_decision",
    @SerialName("status_reason") val statusReason: String? = null,
    val result: String? = null,
    @SerialName("result_verified") val resultVerified: Boolean = false,
    val authorisations: List<Authorisation> = emptyList(),
    @SerialName("has_document") val hasDocument: Boolean = false,
    /** Only from GET /missions/:id: the mission's written result, if the agent wrote one. */
    val document: MissionDocument? = null,
    /** Only from GET /missions/:id: every action the agent proposed beyond the limits, with its status. */
    @SerialName("pending_actions") val pendingActions: List<PendingAction> = emptyList(),
)

/** The written result of a digital project's mission (spec §4, mission_document): Markdown text. */
@Serializable
data class MissionDocument(val id: String, val content: String = "")

/**
 * An appointment the agent proposed (spec §5.4), as frozen: [start] and [end] are the person's local wall-clock time,
 * YYYY-MM-DDTHH:MM with no offset; the phone applies its own time zone.
 */
@Serializable
data class CalendarEvent(val title: String, val start: String, val end: String, val location: String? = null)

/**
 * A mission write the agent proposed beyond the limits (spec §4, pending_action): [tool] is the frozen tool, [reason]
 * the question for the person. [status]: open, confirmed, rejected or expired. [itemTitle]: only from GET /pending.
 * An appointment (tool calendar_create) has its [event] and, once the phone reported, its [outcome]: created, failed,
 * unknown or cancelled.
 */
@Serializable
data class PendingAction(
    val id: String,
    @SerialName("mission_id") val missionId: String,
    val tool: String,
    val reason: String = "",
    val status: String = "open",
    val arguments: JsonObject = JsonObject(emptyMap()),
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("item_title") val itemTitle: String? = null,
    val event: CalendarEvent? = null,
    val outcome: String? = null,
) {
    /** The title a frozen creation or update gives, from its own arguments. */
    val proposedTitle: String? get() = (arguments["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/**
 * A project (spec §4): kind idea, real_world or digital; state exploring, planned, delegated, done or abandoned. The
 * idea sheet is [interest] to [firstAction]; a real_world project has ordered [steps]; a digital one has [missions].
 */
@Serializable
data class Project(
    val id: String,
    val title: String,
    val kind: String,
    val state: String = "exploring",
    val outcome: String = "",
    val limits: String = "",
    val interest: String = "",
    val benefits: String = "",
    val constraints: String = "",
    val unknowns: String = "",
    @SerialName("first_action") val firstAction: String = "",
    val steps: List<ProjectStep> = emptyList(),
    @SerialName("steps_total") val stepsTotal: Int = 0,
    @SerialName("steps_done") val stepsDone: Int = 0,
    val missions: List<Mission> = emptyList(),
)

/** One free node of an idea's mind map (spec §12.5): a short label, its sub-nodes by position (one level at most). */
@Serializable
data class MapNode(val id: String, val label: String, val children: List<MapNode> = emptyList())

/** One of the 5 fixed branches of the map (interest, benefits, constraints, unknowns, first_action), its nodes. */
@Serializable
data class MapBranch(val branch: String, val label: String, val nodes: List<MapNode> = emptyList())

/** GET /api/tdah/projects/:id/map: the idea project, its 5 branches in order, and how many free nodes it holds of [max]. */
@Serializable
data class IdeaMap(
    @SerialName("project_id") val projectId: String,
    val title: String,
    val count: Int = 0,
    val max: Int = 30,
    val branches: List<MapBranch> = emptyList(),
)

/** The relay's TDAH app API, with the TDAH token. It never sees the WebUI cookie. */
class TdahApi(private val relayUrl: String, private val token: String, transport: Interceptor? = null) {
    class TokenRejected : IOException("tdah token rejected")

    /** The relay refused with one of the spec's codes (TDAH_NOT_FOUND, TDAH_UNDO_REFUSED, INVALID_ARGUMENTS). */
    open class Refused(val code: String, val reason: String, val refusalReason: String? = null) :
        IOException("$code: $reason")

    /** 409 with `changed`: the item changed since it was read (expected_updated_at); nothing was written. */
    class Changed(code: String, reason: String) : Refused(code, reason)

    @Serializable
    data class WriteReceipt(@SerialName("change_group_id") val changeGroupId: String? = null, val rows: Int = 0)

    @Serializable
    private data class ItemList(val items: List<Item> = emptyList())

    @Serializable
    private data class CaptureList(val captures: List<Capture> = emptyList())

    @Serializable
    private data class GroupList(val groups: List<Group> = emptyList())

    @Serializable
    private data class ProjectList(val projects: List<Project> = emptyList())

    @Serializable
    private data class OneProject(val project: Project)

    @Serializable
    private data class OneMission(val mission: Mission)

    @Serializable
    private data class PendingList(val pending: List<PendingAction> = emptyList())

    @Serializable
    private data class ChangeList(val changes: List<Change> = emptyList())

    @Serializable
    private data class Claim(val tool: String = "", val event: CalendarEvent? = null)

    @Serializable
    data class AddedNode(@SerialName("node_id") val nodeId: String, @SerialName("change_group_id") val changeGroupId: String? = null)

    /** [reason]: the relay's machine reason when it gives one (ex. map_full, too_deep), apart from its message. */
    @Serializable
    private data class ErrorBody(@SerialName("error_code") val errorCode: String = "", val message: String = "",
                                 val changed: Boolean = false, val reason: String? = null)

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

    suspend fun captures(status: String? = null): List<Capture> {
        val url = "$relayUrl/api/tdah/captures".toHttpUrl().newBuilder()
            .apply { status?.let { addQueryParameter("status", it) } }.build()
        return json.decodeFromString(CaptureList.serializer(), get(url.toString())).captures
    }

    suspend fun groups(): List<Group> =
        json.decodeFromString(GroupList.serializer(), get("$relayUrl/api/tdah/groups")).groups

    /** Every project, with its steps and its missions (GET /api/tdah/projects, no filter: nothing hidden). */
    suspend fun projects(): List<Project> =
        json.decodeFromString(ProjectList.serializer(), get("$relayUrl/api/tdah/projects")).projects

    /** One project with its missions (GET /api/tdah/projects/:id). */
    suspend fun project(id: String): Project =
        json.decodeFromString(OneProject.serializer(), get("$relayUrl/api/tdah/projects/$id")).project

    /** One mission with its authorisations, its document and its proposed actions (GET /api/tdah/missions/:id). */
    suspend fun mission(id: String): Mission =
        json.decodeFromString(OneMission.serializer(), get("$relayUrl/api/tdah/missions/$id")).mission

    /** The person grants one capability to a mission; an already valid one answers with no change to undo. */
    suspend fun grant(missionId: String, capability: String): WriteReceipt =
        post("$relayUrl/api/tdah/missions/$missionId/authorisations",
            JsonObject(mapOf("capability" to JsonPrimitive(capability))))

    /** The person ends one authorisation (revoked_at set, the row stays). */
    suspend fun revoke(missionId: String, authorisationId: String): WriteReceipt {
        val request = Request.Builder().url("$relayUrl/api/tdah/missions/$missionId/authorisations/$authorisationId")
            .auth().delete().build()
        return json.decodeFromString(WriteReceipt.serializer(), send(request))
    }

    /** The person checks a done mission's result, or takes the check back. */
    suspend fun verify(missionId: String, verified: Boolean): WriteReceipt =
        post("$relayUrl/api/tdah/missions/$missionId/verify", JsonObject(mapOf("verified" to JsonPrimitive(verified))))

    /** The open, unexpired actions the agent proposed beyond a mission's limits, each with the item it touches. */
    suspend fun pending(): List<PendingAction> =
        json.decodeFromString(PendingList.serializer(), get("$relayUrl/api/tdah/pending")).pending

    /** Runs one frozen action, once; its receipt is the write's. */
    suspend fun confirm(confirmationId: String): WriteReceipt =
        json.decodeFromString(WriteReceipt.serializer(), send(Request.Builder()
            .url("$relayUrl/api/tdah/confirmations/$confirmationId").auth().post(ByteArray(0).toRequestBody(null)).build()))

    /**
     * The person's « Valider » on an appointment (spec §5.4): the relay claims it once, writes nothing, and gives back
     * the frozen event, the one the phone writes. An answer without an appointment's event is not written.
     */
    suspend fun claimAppointment(confirmationId: String): CalendarEvent {
        val claim = json.decodeFromString(Claim.serializer(), send(Request.Builder()
            .url("$relayUrl/api/tdah/confirmations/$confirmationId").auth().post(ByteArray(0).toRequestBody(null)).build()))
        return claim.event?.takeIf { claim.tool == "calendar_create" } ?: throw IOException("not an appointment claim")
    }

    /** What the phone did with a claimed appointment: created, failed (with an optional short [detail]) or unknown. */
    suspend fun reportAppointment(confirmationId: String, outcome: String, detail: String? = null) {
        val fields = buildMap {
            put("outcome", JsonPrimitive(outcome))
            detail?.let { put("detail", JsonPrimitive(it)) }
        }
        post("$relayUrl/api/tdah/calendar/$confirmationId/outcome", JsonObject(fields))
    }

    /** The phone deleted the appointment it created, at the person's request. */
    suspend fun reportAppointmentCancelled(confirmationId: String) {
        send(Request.Builder().url("$relayUrl/api/tdah/calendar/$confirmationId/cancelled").auth()
            .post(ByteArray(0).toRequestBody(null)).build())
    }

    /** Closes one frozen action without running it. */
    suspend fun reject(confirmationId: String) {
        send(Request.Builder().url("$relayUrl/api/tdah/pending/$confirmationId/reject").auth()
            .post(ByteArray(0).toRequestBody(null)).build())
    }

    /** The person's own triage of an item (actor user on the relay, undoable). The reason is optional; delegating
     *  names who takes it. [expectedUpdatedAt]: the item as read; if it changed since, [Changed] and nothing written. */
    suspend fun setState(itemId: String, state: String, reason: String?, postponedUntil: String? = null,
                         delegatedTo: String? = null, expectedUpdatedAt: String? = null): WriteReceipt {
        val fields = buildMap {
            put("state", JsonPrimitive(state))
            reason?.let { put("reason", JsonPrimitive(it)) }
            postponedUntil?.let { put("postponed_until", JsonPrimitive(it)) }
            delegatedTo?.let { put("delegated_to", JsonPrimitive(it)) }
            expectedUpdatedAt?.let { put("expected_updated_at", JsonPrimitive(it)) }
        }
        val request = Request.Builder().url("$relayUrl/api/tdah/items/$itemId/state").auth()
            .post(JsonObject(fields).toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return json.decodeFromString(WriteReceipt.serializer(), send(request))
    }

    /** The person picks a day for an uncertain date: it becomes firm, their words stay (undoable). [day]: YYYY-MM-DD. */
    suspend fun setDue(itemId: String, day: String): WriteReceipt =
        post("$relayUrl/api/tdah/items/$itemId/due", JsonObject(mapOf("due_at" to JsonPrimitive(day))))

    /** The person makes one of the stored alternatives the next action, with its stored reason (undoable). */
    suspend fun chooseNext(itemId: String): WriteReceipt =
        post("$relayUrl/api/tdah/next-action/choose", JsonObject(mapOf("item_id" to JsonPrimitive(itemId))))

    /** An idea's mind map (spec §12.5): the 5 branches and their nodes. */
    suspend fun ideaMap(projectId: String): IdeaMap =
        json.decodeFromString(IdeaMap.serializer(), get("$relayUrl/api/tdah/projects/$projectId/map"))

    /** The person adds a node under a branch, or under a node with [parentId] (one undoable change group). */
    suspend fun addIdeaNode(projectId: String, branch: String, parentId: String?, label: String): AddedNode {
        val fields = buildMap {
            put("branch", JsonPrimitive(branch))
            parentId?.let { put("parent_id", JsonPrimitive(it)) }
            put("label", JsonPrimitive(label))
        }
        val request = Request.Builder().url("$relayUrl/api/tdah/projects/$projectId/map/nodes").auth()
            .post(JsonObject(fields).toString().toRequestBody(JSON)).build()
        return json.decodeFromString(AddedNode.serializer(), send(request))
    }

    /** The person renames a node (one undoable change group). */
    suspend fun renameIdeaNode(nodeId: String, label: String): WriteReceipt {
        val request = Request.Builder().url("$relayUrl/api/tdah/map/nodes/$nodeId").auth()
            .patch(JsonObject(mapOf("label" to JsonPrimitive(label))).toString().toRequestBody(JSON)).build()
        return json.decodeFromString(WriteReceipt.serializer(), send(request))
    }

    /** The person removes a node and its sub-nodes (one undoable change group). */
    suspend fun removeIdeaNode(nodeId: String): WriteReceipt {
        val request = Request.Builder().url("$relayUrl/api/tdah/map/nodes/$nodeId").auth().delete().build()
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

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }

    private fun Request.Builder.auth(): Request.Builder = header("Authorization", "Bearer $token")

    private suspend fun post(url: String, body: JsonObject): WriteReceipt {
        val request = Request.Builder().url(url).auth()
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return json.decodeFromString(WriteReceipt.serializer(), send(request))
    }

    private suspend fun get(url: String): String = send(Request.Builder().url(url).auth().get().build())

    private suspend fun send(request: Request): String = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            when {
                response.code == 401 -> throw TokenRejected()
                !response.isSuccessful -> {
                    val error = runCatching { json.decodeFromString(ErrorBody.serializer(), body) }.getOrNull()
                    if (error != null && error.errorCode.isNotEmpty()) {
                        if (response.code == 409 && error.changed) throw Changed(error.errorCode, error.message)
                        throw Refused(error.errorCode, error.message, error.reason)
                    }
                    throw IOException("HTTP ${response.code}")
                }
                else -> body
            }
        }
    }
}
