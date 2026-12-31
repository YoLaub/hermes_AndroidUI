package com.example.hermes.atelier.data

import com.example.hermes.atelier.Detail
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class ExportedFile(val name: String, val bytes: ByteArray)

/** The relay's /api/story (SPEC-ecriture-hermes §6.1). Every call fails with an [IOException] and nothing else. */
class StoryApi(private val connection: Connection, transport: Interceptor? = null) {
    class TokenRejected : IOException("story token rejected")

    /** The relay said no, with one of the spec's codes, or `HTTP_<status>` when it was not the relay that answered. */
    class Refused(val code: String, val status: Int) : IOException(code)

    @Serializable private data class ExportBody(val name: String, val data: String)
    @Serializable private data class Ideas(val ideas: List<Idea>)
    @Serializable private data class Stories(val stories: List<Story>)
    @Serializable private data class ErrorBody(@SerialName("error_code") val code: String)

    private val http = OkHttpClient.Builder()
        .apply { transport?.let(::addInterceptor) }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun ideas(): List<Idea> = send("GET", "/ideas", Ideas.serializer()).ideas

    /** [PendingIdea.clientId] makes a second send of the same idea harmless. */
    suspend fun drop(idea: PendingIdea): Idea = send("POST", "/ideas", Idea.serializer(),
        body("text" to idea.text, "source" to idea.source, "client_id" to idea.clientId))

    suspend fun file(ideaId: String, storyId: String?): Done = send("POST", "/ideas/$ideaId/file", Done.serializer(),
        JsonObject(mapOf("story_id" to (storyId?.let(::JsonPrimitive) ?: JsonNull))))

    suspend fun stories(): List<Story> = send("GET", "/stories", Stories.serializer()).stories

    suspend fun notebook(storyId: String): Notebook = send("GET", "/stories/$storyId", Notebook.serializer())

    suspend fun updateStory(storyId: String, title: String? = null, state: String? = null, format: String? = null, target: Int? = null): Done =
        send("PATCH", "/stories/$storyId", Done.serializer(),
            JsonObject(body("title" to title, "state" to state, "format" to format) + listOfNotNull(target?.let { "target" to JsonPrimitive(it) })))

    /** The paths of a game that lead to the missing scene [to] now lead to [sceneId]. */
    suspend fun link(storyId: String, to: String, sceneId: String): Done =
        send("POST", "/stories/$storyId/links", Done.serializer(), body("to" to to, "scene_id" to sceneId))

    /** The story as a zip file for one support. */
    suspend fun export(storyId: String, support: String): ExportedFile {
        val made = send("GET", "/stories/$storyId/export/$support", ExportBody.serializer())
        val bytes = try { Base64.getDecoder().decode(made.data) } catch (error: IllegalArgumentException) { throw IOException("unreadable file", error) }
        return ExportedFile(made.name.substringAfterLast('/'), bytes)
    }

    suspend fun deleteStory(storyId: String) { send("DELETE", "/stories/$storyId", Done.serializer()) }

    suspend fun undo(storyId: String, group: String) {
        send("POST", "/stories/$storyId/undo/$group", Done.serializer(), JsonObject(emptyMap()))
    }

    suspend fun say(storyId: String, text: String, clientId: String?): Turn = send("POST", "/stories/$storyId/turns",
        Turn.serializer(), body("text" to text, "client_id" to clientId))

    suspend fun retry(storyId: String, turnId: String): Turn =
        send("POST", "/stories/$storyId/turns/$turnId/retry", Turn.serializer(), JsonObject(emptyMap()))

    suspend fun decide(storyId: String, proposalId: String, accepted: Boolean, edits: JsonObject? = null): Done =
        send("POST", "/stories/$storyId/proposals/$proposalId", Done.serializer(), buildJsonObject {
            put("accepted", JsonPrimitive(accepted))
            edits?.let { put("edits", it) }
        })

    /** Has the agent prepare a change through the whole story. */
    suspend fun revise(storyId: String, text: String, clientId: String): Revision =
        send("POST", "/stories/$storyId/revisions", Revision.serializer(), body("text" to text, "client_id" to clientId))

    /** Writes the changes [chosen]; none chosen gives the revision up. */
    suspend fun applyRevision(storyId: String, revisionId: String, chosen: List<String>): Done =
        send("POST", "/stories/$storyId/revisions/$revisionId", Done.serializer(),
            buildJsonObject { put("apply", buildJsonArray { chosen.forEach { add(JsonPrimitive(it)) } }) })

    suspend fun retryRevision(storyId: String, revisionId: String): Revision =
        send("POST", "/stories/$storyId/revisions/$revisionId/retry", Revision.serializer(), JsonObject(emptyMap()))

    /** Adds an element, or corrects [entryId]. */
    suspend fun saveEntry(storyId: String, entryId: String?, kind: String, content: String): Done =
        if (entryId == null) send("POST", "/stories/$storyId/entries", Done.serializer(), body("kind" to kind, "content" to content))
        else send("PATCH", "/stories/$storyId/entries/$entryId", Done.serializer(), body("content" to content))

    suspend fun removeEntry(storyId: String, entryId: String): Done =
        send("DELETE", "/stories/$storyId/entries/$entryId", Done.serializer())

    /** Adds a scene, or changes [Scene.id]. */
    suspend fun saveScene(storyId: String, scene: Scene): Done = sceneFields(scene).let { fields ->
        if (scene.id.isEmpty()) send("POST", "/stories/$storyId/scenes", Done.serializer(), fields)
        else send("PATCH", "/stories/$storyId/scenes/${scene.id}", Done.serializer(), fields)
    }

    suspend fun removeScene(storyId: String, sceneId: String): Done =
        send("DELETE", "/stories/$storyId/scenes/$sceneId", Done.serializer())

    /** Adds a sheet, or changes [Sheet.id]. An empty box is taken away. */
    suspend fun saveSheet(storyId: String, sheet: Sheet): Done {
        val fields = buildJsonObject {
            if (sheet.id.isEmpty()) put("kind", JsonPrimitive(sheet.kind))
            put("title", JsonPrimitive(sheet.title))
            put("names", buildJsonArray { sheet.names.forEach { add(JsonPrimitive(it)) } })
            put("boxes", body(*sheet.boxes.toList().toTypedArray()))
        }
        return if (sheet.id.isEmpty()) send("POST", "/stories/$storyId/sheets", Done.serializer(), fields)
        else send("PATCH", "/stories/$storyId/sheets/${sheet.id}", Done.serializer(), fields)
    }

    /** Character, enemy or boss: the relay keeps every box. */
    suspend fun turnSheet(storyId: String, sheetId: String, kind: String): Done =
        send("PATCH", "/stories/$storyId/sheets/$sheetId", Done.serializer(), body("kind" to kind))

    suspend fun removeSheet(storyId: String, sheetId: String): Done =
        send("DELETE", "/stories/$storyId/sheets/$sheetId", Done.serializer())

    suspend fun reorder(storyId: String, sceneIds: List<String>): Done = send("PUT", "/stories/$storyId/scenes/order",
        Done.serializer(), buildJsonObject { put("ids", buildJsonArray { sceneIds.forEach { add(JsonPrimitive(it)) } }) })

    private suspend fun <T> send(method: String, path: String, serializer: KSerializer<T>, body: JsonElement? = null): T =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url("${connection.relayUrl}/api/story$path")
                .header("Authorization", "Bearer ${connection.token}")
                .method(method, body?.toString()?.toRequestBody(JSON)).build()
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.code == 401) throw TokenRejected()
                if (!response.isSuccessful) {
                    val code = runCatching { json.decodeFromString(ErrorBody.serializer(), text).code }.getOrNull()
                    throw Refused(code ?: "HTTP_${response.code}", response.code)
                }
                try {
                    json.decodeFromString(serializer, text)
                } catch (error: SerializationException) {
                    throw IOException("unreadable answer", error)
                }
            }
        }

    companion object {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        private val JSON = "application/json".toMediaType()

        private fun body(vararg fields: Pair<String, String?>) =
            JsonObject(fields.mapNotNull { (name, value) -> value?.let { name to JsonPrimitive(it) } }.toMap())

        /** A scene as the relay takes it, for a save or for the edits of a proposal. */
        fun sceneFields(scene: Scene): JsonObject = buildJsonObject {
            put("title", JsonPrimitive(scene.title))
            put("summary", JsonPrimitive(scene.summary))
            put("place", JsonPrimitive(scene.place))
            put("who", buildJsonArray { scene.who.forEach { add(JsonPrimitive(it)) } })
            put("wants", JsonPrimitive(scene.wants))
            put("changes", JsonPrimitive(scene.changes))
            put("act", scene.act?.let(::JsonPrimitive) ?: JsonNull)
            put("sequence", JsonPrimitive(scene.sequence.orEmpty()))
            put("notes", JsonPrimitive(scene.notes))
            Detail.entries.forEach { put(it.key, JsonPrimitive(it.of(scene))) }
        }
    }
}
