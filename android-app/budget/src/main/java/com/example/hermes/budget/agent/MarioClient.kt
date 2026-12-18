package com.example.hermes.budget.agent

import com.example.hermes.core.model.ApprovalRespondRequest
import com.example.hermes.core.model.ChatAttachment
import com.example.hermes.core.model.ChatMessage
import com.example.hermes.core.model.ChatStartRequest
import com.example.hermes.core.model.ChatStartResponse
import com.example.hermes.core.model.ClarifyRespondRequest
import com.example.hermes.core.model.HermesSseEvent
import com.example.hermes.core.model.LoginRequest
import com.example.hermes.core.model.NewSessionRequest
import com.example.hermes.core.model.NewSessionResponse
import com.example.hermes.core.model.SessionDetail
import com.example.hermes.core.model.UploadResponse
import com.example.hermes.core.network.AuthInterceptor
import com.example.hermes.core.network.HermesSseClient
import com.example.hermes.core.network.RequestProfile
import com.example.hermes.features.chat.messageWithAttachments
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MultipartBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The WebUI calls of the Agent tab. Every request is pinned to the `mario` profile (request tag, so a profile cookie
 * set by the server never switches it). On HTTP 401 the client logs in once with the stored password and retries.
 * [transport] replaces the network in tests.
 */
class MarioClient(
    private val webuiUrl: String,
    private val password: suspend () -> String,
    private val auth: AuthInterceptor,
    transport: Interceptor? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; encodeDefaults = true }
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(auth)
        .apply { transport?.let(::addInterceptor) }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val sse = HermesSseClient(auth)

    init {
        auth.activeProfile = PROFILE
    }

    suspend fun login(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = json.encodeToString(LoginRequest.serializer(), LoginRequest(password()))
            execute(post("/api/auth/login", body))
            Unit
        }
    }

    suspend fun newSession(): String {
        val body = json.encodeToString(NewSessionRequest.serializer(), NewSessionRequest(profile = PROFILE))
        val reply = json.decodeFromString(NewSessionResponse.serializer(), call { post("/api/session/new", body) })
        return reply.sessionId.ifEmpty { throw IOException("the WebUI returned no session id") }
    }

    suspend fun history(sessionId: String): List<ChatMessage> {
        val url = "$webuiUrl/api/session".toHttpUrl().newBuilder()
            .addQueryParameter("session_id", sessionId).addQueryParameter("messages", "1")
            .addQueryParameter("msg_limit", "200").build()
        val text = sessionCall { Request.Builder().url(url).tag(RequestProfile::class.java, MARIO).get().build() }
        val element = json.parseToJsonElement(text)
        val session = (element as? JsonObject)?.get("session") ?: element
        return json.decodeFromJsonElement<SessionDetail>(session).messages
    }

    /** Sends a file to the session's attachment folder on the WebUI; pass the result to [start]. */
    suspend fun upload(sessionId: String, filename: String, bytes: ByteArray, mime: String): UploadResponse {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("session_id", sessionId)
            .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType()))
            .build()
        val text = sessionCall {
            Request.Builder().url("$webuiUrl/api/upload").tag(RequestProfile::class.java, MARIO).post(form).build()
        }
        return json.decodeFromString(UploadResponse.serializer(), text)
    }

    /**
     * Starts a turn and returns its stream id; read it with [stream]. The WebUI embeds images only, so other files
     * are also named by path in the text, as the WebUI client does.
     */
    suspend fun start(sessionId: String, text: String, attachments: List<ChatAttachment> = emptyList()): String {
        val request = ChatStartRequest(sessionId, messageWithAttachments(text, attachments), profile = PROFILE,
            attachments = attachments)
        val body = json.encodeToString(ChatStartRequest.serializer(), request)
        val reply = json.decodeFromString(ChatStartResponse.serializer(), sessionCall { post("/api/chat/start", body) })
        return reply.streamId ?: reply.activeStreamId ?: throw IOException(reply.error ?: "no stream id")
    }

    fun stream(streamId: String): Flow<HermesSseEvent> = sse.streamChatEvents(webuiUrl, streamId)

    suspend fun cancel(streamId: String) {
        // The WebUI serves the stop as GET only: a POST is answered 404.
        val url = "$webuiUrl/api/chat/cancel".toHttpUrl().newBuilder().addQueryParameter("stream_id", streamId).build()
        call { Request.Builder().url(url).get().build() }
    }

    suspend fun answer(sessionId: String, text: String) {
        val body = json.encodeToString(ClarifyRespondRequest.serializer(), ClarifyRespondRequest(sessionId, text))
        call { post("/api/clarify/respond", body) }
    }

    suspend fun approve(sessionId: String, approvalId: String, approved: Boolean) {
        val body = json.encodeToString(
            ApprovalRespondRequest.serializer(), ApprovalRespondRequest(sessionId, approvalId, approved)
        )
        call { post("/api/approval/respond", body) }
    }

    private fun post(path: String, body: String): Request = Request.Builder().url("$webuiUrl$path")
        .tag(RequestProfile::class.java, MARIO).post(body.toRequestBody(jsonType)).build()

    /** Runs the request; on 401 logs in once and runs it again. Returns the body. */
    private suspend fun call(build: () -> Request): String = withContext(Dispatchers.IO) {
        try {
            execute(build())
        } catch (unauthorized: Unauthorized) {
            login().getOrThrow()
            execute(build())
        }
    }

    /**
     * A call about one session: 404 or 409 means the WebUI no longer serves it to `mario` (deleted, or stored under
     * another profile), so it throws [SessionGone] instead of a plain failure.
     */
    private suspend fun sessionCall(build: () -> Request): String = try {
        call(build)
    } catch (error: HttpError) {
        if (error.code == 404 || error.code == 409) throw SessionGone() else throw error
    }

    private fun execute(request: Request): String = http.newCall(request).execute().use { response ->
        val text = response.body?.string().orEmpty()
        if (response.code == 401) throw Unauthorized()
        if (!response.isSuccessful) throw HttpError(response.code)
        text
    }

    private open class HttpError(val code: Int) : IOException("HTTP $code")

    private class Unauthorized : HttpError(401)

    companion object {
        const val PROFILE = "mario"
        private val MARIO = RequestProfile(PROFILE)
    }
}

/** The session is no longer Mario's on the WebUI: start a new one instead of retrying it. */
class SessionGone : IOException("session gone")
