package com.example.hermes.core.network

import com.example.hermes.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val MEMORY_OWNER_TOKEN_HEADER = "X-Memory-Owner-Token"

class HermesApiClient(
    val authInterceptor: AuthInterceptor,
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(authInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build(),
    // Talks to the mobile relay, a different server from Hermes: it must never receive the Hermes session cookie.
    val relayClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun checkHealth(baseUrl: String): Result<HealthResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/health")
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun checkAuthStatus(baseUrl: String): Result<AuthStatusResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/auth/status")
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun login(baseUrl: String, password: String): Result<LoginResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(LoginRequest(password)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/auth/login")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun logout(baseUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/auth/logout")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        try {
            okHttpClient.newCall(request).execute().use { response ->
                Result.success(response.isSuccessful)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getProfiles(baseUrl: String): Result<ProfilesResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/profiles")
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun switchProfile(baseUrl: String, name: String): Result<SwitchProfileResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(SwitchProfileRequest(name)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/profile/switch")
            .post(body)
            .build()
        val result: Result<SwitchProfileResponse> = executeRequest(request)
        if (result.isSuccess) {
            authInterceptor.activeProfile = name
        }
        result
    }

    suspend fun createProfile(baseUrl: String, req: CreateProfileRequest): Result<CreateProfileResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(req).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/profile/create")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun deleteProfile(baseUrl: String, name: String): Result<DeleteProfileResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(DeleteProfileRequest(name)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/profile/delete")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun getProviders(baseUrl: String): Result<ProvidersResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/providers")
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun getMemoryValidations(relayUrl: String, ownerToken: String): Result<MemoryValidationsResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$relayUrl/api/memory/validations?limit=50")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .get()
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun getMemoryProfiles(relayUrl: String, ownerToken: String): Result<MemoryProfilesResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$relayUrl/api/memory/profiles")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .get()
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun createMemoryProfile(
        relayUrl: String,
        ownerToken: String,
        name: String,
        read: List<String>,
        write: List<String>
    ): Result<MemoryProfileCreated> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(MemoryProfileCreateRequest(name, read, write)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$relayUrl/api/memory/profiles")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .post(body)
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun setMemoryProfileGrants(
        relayUrl: String,
        ownerToken: String,
        name: String,
        read: List<String>,
        write: List<String>
    ): Result<MemoryValidationDecisionResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(MemoryProfileGrantsRequest(read, write)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$relayUrl/api/memory/profiles/${java.net.URLEncoder.encode(name, "UTF-8")}/grants")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .put(body)
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun revokeMemoryProfile(
        relayUrl: String,
        ownerToken: String,
        name: String
    ): Result<MemoryValidationDecisionResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$relayUrl/api/memory/profiles/${java.net.URLEncoder.encode(name, "UTF-8")}/revoke")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .post("".toRequestBody(jsonMediaType))
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun getMemoryMandates(relayUrl: String, ownerToken: String): Result<MemoryMandatesResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$relayUrl/api/memory/mandates")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .get()
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun createMemoryMandate(
        relayUrl: String,
        ownerToken: String,
        profile: String,
        label: String,
        hosts: List<String>,
        folders: List<String>,
        expiresAt: String
    ): Result<MemoryMandateCreated> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(MemoryMandateCreateRequest(profile, label, hosts, folders, expiresAt))
            .toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$relayUrl/api/memory/mandates")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .post(body)
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun revokeMemoryMandate(
        relayUrl: String,
        ownerToken: String,
        mandateId: String
    ): Result<MemoryValidationDecisionResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$relayUrl/api/memory/mandates/${java.net.URLEncoder.encode(mandateId, "UTF-8")}/revoke")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .post("".toRequestBody(jsonMediaType))
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun getMemoryActions(relayUrl: String, ownerToken: String): Result<MemoryActionsResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$relayUrl/api/memory/actions")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .get()
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun decideMemoryAction(
        relayUrl: String,
        ownerToken: String,
        actionId: String,
        decision: String
    ): Result<MemoryValidationDecisionResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(MemoryValidationDecisionRequest(decision)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$relayUrl/api/memory/actions/${java.net.URLEncoder.encode(actionId, "UTF-8")}")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .post(body)
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun decideMemoryValidation(
        relayUrl: String,
        ownerToken: String,
        eventId: String,
        decision: String
    ): Result<MemoryValidationDecisionResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(MemoryValidationDecisionRequest(decision)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$relayUrl/api/memory/validations/${java.net.URLEncoder.encode(eventId, "UTF-8")}")
            .header(MEMORY_OWNER_TOKEN_HEADER, ownerToken)
            .post(body)
            .build()
        executeRequest(request, relayClient)
    }

    suspend fun getProfileEnv(baseUrl: String): Result<ProfileEnvResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/profile/env")
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun setProfileEnvVar(baseUrl: String, key: String, value: String?): Result<SetProfileEnvVarResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(SetProfileEnvVarRequest(key, value)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/profile/env")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun deleteProfileEnvVar(baseUrl: String, key: String): Result<SetProfileEnvVarResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(mapOf("key" to key)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/profile/env/delete")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun setProviderKey(baseUrl: String, provider: String, apiKey: String?): Result<ProviderKeyResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(SetProviderKeyRequest(provider, apiKey)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/providers")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun deleteProviderKey(baseUrl: String, provider: String): Result<ProviderKeyResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(mapOf("provider" to provider)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/providers/delete")
            .post(body)
            .build()
        executeRequest(request)
    }

    /** [profile] set: read as that agent without touching the current one, for calls made in the background. */
    private fun Request.Builder.asProfile(profile: String?) =
        apply { if (profile != null) tag(RequestProfile::class.java, RequestProfile(profile)) }

    suspend fun getSessions(baseUrl: String, allProfiles: Boolean = false, profile: String? = null): Result<SessionsResponse> = withContext(Dispatchers.IO) {
        val url = if (allProfiles) "$baseUrl/api/sessions?all_profiles=1" else "$baseUrl/api/sessions"
        val request = Request.Builder()
            .url(url)
            .asProfile(profile)
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun getSession(baseUrl: String, sessionId: String, msgLimit: Int = 100): Result<SessionDetail> = withContext(Dispatchers.IO) {
        val url = "$baseUrl/api/session?session_id=$sessionId&messages=1&msg_limit=$msgLimit"
        val request = Request.Builder()
            .url(url)
            .get()
            .build()
        try {
            okHttpClient.newCall(request).execute().use { response ->
                val bodyString = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}: $bodyString")
                }
                val element = json.parseToJsonElement(bodyString)
                val detail = if (element is JsonObject && element.containsKey("session")) {
                    json.decodeFromJsonElement<SessionDetail>(element["session"]!!)
                } else {
                    json.decodeFromJsonElement<SessionDetail>(element)
                }
                Result.success(detail)
            }
        } catch (e: Exception) {
            android.util.Log.e("HermesApiClient", "Failed to parse session $sessionId", e)
            Result.failure(e)
        }
    }

    suspend fun newSession(
        baseUrl: String,
        workspace: String? = null,
        model: String? = null,
        modelProvider: String? = null,
        profile: String? = null
    ): Result<NewSessionResponse> = withContext(Dispatchers.IO) {
        val reqModel = NewSessionRequest(workspace, model, modelProvider, profile)
        val body = json.encodeToString(reqModel).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/new")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun deleteSession(baseUrl: String, sessionId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = """{"session_id":"$sessionId"}""".toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/delete")
            .post(body)
            .build()
        executeEmptyResponse(request)
    }

    suspend fun renameSession(baseUrl: String, sessionId: String, title: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val payload = mapOf("session_id" to sessionId, "title" to title)
        val body = json.encodeToString(payload).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/rename")
            .post(body)
            .build()
        executeEmptyResponse(request)
    }

    suspend fun searchSessions(baseUrl: String, query: String, content: Boolean = true): Result<List<SessionSummary>> = withContext(Dispatchers.IO) {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val contentFlag = if (content) "1" else "0"
        val request = Request.Builder()
            .url("$baseUrl/api/sessions/search?q=$q&content=$contentFlag&depth=10")
            .get()
            .build()
        val result: Result<SessionSearchResponse> = executeRequest(request)
        result.map { it.sessions }
    }

    suspend fun repairSessions(baseUrl: String): Result<SessionRepairResponse> = withContext(Dispatchers.IO) {
        val body = "{}".toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/recovery/repair-safe")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun clearSession(baseUrl: String, sessionId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = """{"session_id":"$sessionId"}""".toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/clear")
            .post(body)
            .build()
        executeEmptyResponse(request)
    }

    /** Removes the last exchange and gives back the user's text, to be sent again (WebUI /retry). */
    suspend fun retrySession(baseUrl: String, sessionId: String): Result<RetryResponse> = withContext(Dispatchers.IO) {
        val body = """{"session_id":"$sessionId"}""".toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/retry")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun undoSession(baseUrl: String, sessionId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = """{"session_id":"$sessionId"}""".toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/undo")
            .post(body)
            .build()
        executeEmptyResponse(request)
    }

    suspend fun startChatTurn(baseUrl: String, chatRequest: ChatStartRequest): Result<ChatStartResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(chatRequest).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/chat/start")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun goalCommand(baseUrl: String, goalRequest: GoalRequest): Result<GoalResponse> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(goalRequest).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/goal")
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun cancelStream(baseUrl: String, streamId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        // The WebUI serves the stop as GET only: a POST is answered 404.
        val url = "$baseUrl/api/chat/cancel".toHttpUrl().newBuilder().addQueryParameter("stream_id", streamId).build()
        val request = Request.Builder().url(url).get().build()
        executeEmptyResponse(request)
    }

    suspend fun steerStream(baseUrl: String, streamId: String, message: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(SteerStreamRequest(streamId, message)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/chat/steer")
            .post(body)
            .build()
        executeEmptyResponse(request)
    }

    /** false: the server no longer waits for this answer (expired, or answered elsewhere). */
    suspend fun respondApproval(baseUrl: String, sessionId: String, approvalId: String, approved: Boolean): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(ApprovalRespondRequest(sessionId, approvalId, approved)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/approval/respond")
            .post(body)
            .build()
        executeRequest<ApprovalRespondResponse>(request).map { it.accepted }
    }

    suspend fun respondClarify(baseUrl: String, sessionId: String, answer: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(ClarifyRespondRequest(sessionId, answer)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/clarify/respond")
            .post(body)
            .build()
        executeEmptyResponse(request)
    }

    suspend fun getSkills(baseUrl: String, category: String? = null): Result<SkillsResponse> = withContext(Dispatchers.IO) {
        val url = if (category != null) "$baseUrl/api/skills?category=$category" else "$baseUrl/api/skills"
        val request = Request.Builder().url(url).get().build()
        executeRequest(request)
    }

    suspend fun getSkillContent(baseUrl: String, name: String, file: String? = null): Result<SkillDetailResponse> = withContext(Dispatchers.IO) {
        val url = if (file != null) "$baseUrl/api/skills/content?name=$name&file=$file" else "$baseUrl/api/skills/content?name=$name"
        val request = Request.Builder().url(url).get().build()
        executeRequest(request)
    }

    suspend fun saveSkill(baseUrl: String, name: String, content: String, category: String? = null): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(SaveSkillRequest(name, content, category)).toRequestBody(jsonMediaType)
        val request = Request.Builder().url("$baseUrl/api/skills/save").post(body).build()
        executeEmptyResponse(request)
    }

    suspend fun deleteSkill(baseUrl: String, name: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(DeleteSkillRequest(name)).toRequestBody(jsonMediaType)
        val request = Request.Builder().url("$baseUrl/api/skills/delete").post(body).build()
        executeEmptyResponse(request)
    }

    suspend fun getMemory(baseUrl: String): Result<MemoryResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$baseUrl/api/memory").get().build()
        executeRequest(request)
    }

    suspend fun saveMemory(baseUrl: String, section: String, content: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(SaveMemoryRequest(section, content)).toRequestBody(jsonMediaType)
        val request = Request.Builder().url("$baseUrl/api/memory/write").post(body).build()
        executeEmptyResponse(request)
    }

    suspend fun getCrons(baseUrl: String, allProfiles: Boolean = false, profile: String? = null): Result<CronsResponse> = withContext(Dispatchers.IO) {
        val url = if (allProfiles) "$baseUrl/api/crons?all_profiles=1" else "$baseUrl/api/crons"
        executeRequest(Request.Builder().url(url).asProfile(profile).get().build())
    }

    /** The latest result of a job, read from the agent that owns it. */
    suspend fun getCronOutput(baseUrl: String, jobId: String, ownerProfile: String): Result<CronOutputResponse> = withContext(Dispatchers.IO) {
        executeRequest(Request.Builder().url("$baseUrl/api/crons/output?job_id=$jobId&limit=1").asProfile(ownerProfile).get().build())
    }

    /** The approval this conversation waits for, or null. */
    suspend fun getPendingApproval(baseUrl: String, sessionId: String): Result<ApprovalPayload?> = withContext(Dispatchers.IO) {
        executeRequest<PendingApprovalResponse>(Request.Builder().url("$baseUrl/api/approval/pending?session_id=$sessionId").get().build())
            .map { it.pending }
    }

    /** The question this conversation waits for an answer to, or null. */
    suspend fun getPendingClarify(baseUrl: String, sessionId: String): Result<ClarifyPayload?> = withContext(Dispatchers.IO) {
        executeRequest<PendingClarifyResponse>(Request.Builder().url("$baseUrl/api/clarify/pending?session_id=$sessionId").get().build())
            .map { it.pending }
    }

    suspend fun getWorkspaces(baseUrl: String): Result<WorkspacesResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/workspaces")
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun addWorkspace(baseUrl: String, path: String, name: String? = null): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(AddWorkspaceRequest(path, name)).toRequestBody(jsonMediaType)
        val request = Request.Builder().url("$baseUrl/api/workspaces/add").post(body).build()
        executeEmptyResponse(request)
    }

    suspend fun removeWorkspace(baseUrl: String, path: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(RemoveWorkspaceRequest(path)).toRequestBody(jsonMediaType)
        val request = Request.Builder().url("$baseUrl/api/workspaces/remove").post(body).build()
        executeEmptyResponse(request)
    }

    suspend fun listFiles(baseUrl: String, sessionId: String, path: String = "."): Result<DirectoryListingResponse> = withContext(Dispatchers.IO) {
        executeRequest(Request.Builder().url(fileUrl(baseUrl, "/api/list", sessionId, path)).get().build())
    }

    suspend fun readFile(baseUrl: String, sessionId: String, path: String): Result<FileContentResponse> = withContext(Dispatchers.IO) {
        executeRequest(Request.Builder().url(fileUrl(baseUrl, "/api/file", sessionId, path)).get().build())
    }

    suspend fun createFile(baseUrl: String, sessionId: String, path: String, content: String): Result<Boolean> =
        postFile(baseUrl, "/api/file/create", mapOf("session_id" to sessionId, "path" to path, "content" to content))

    suspend fun saveFile(baseUrl: String, sessionId: String, path: String, content: String): Result<Boolean> =
        postFile(baseUrl, "/api/file/save", mapOf("session_id" to sessionId, "path" to path, "content" to content))

    suspend fun renameFile(baseUrl: String, sessionId: String, path: String, newName: String): Result<Boolean> =
        postFile(baseUrl, "/api/file/rename", mapOf("session_id" to sessionId, "path" to path, "new_name" to newName))

    suspend fun deleteFile(baseUrl: String, sessionId: String, path: String): Result<Boolean> =
        postFile(baseUrl, "/api/file/delete", mapOf("session_id" to sessionId, "path" to path))

    /** File names may hold spaces and accents: the query is encoded, never concatenated. */
    private fun fileUrl(baseUrl: String, route: String, sessionId: String, path: String): HttpUrl =
        "$baseUrl$route".toHttpUrl().newBuilder()
            .addQueryParameter("session_id", sessionId)
            .addQueryParameter("path", path)
            .build()

    private suspend fun postFile(baseUrl: String, route: String, fields: Map<String, String>): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(fields).toRequestBody(jsonMediaType)
        executeEmptyResponse(Request.Builder().url("$baseUrl$route").post(body).build())
    }

    suspend fun uploadFile(
        baseUrl: String,
        sessionId: String,
        filename: String,
        fileBytes: ByteArray,
        mimeType: String
    ): Result<UploadResponse> = withContext(Dispatchers.IO) {
        val fileBody = fileBytes.toRequestBody(mimeType.toMediaType())
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("session_id", sessionId)
            .addFormDataPart("file", filename, fileBody)
            .build()

        val request = Request.Builder()
            .url("$baseUrl/api/upload")
            .post(multipart)
            .build()
        executeRequest(request)
    }

    suspend fun getYoloStatus(baseUrl: String, sessionId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/session/yolo?session_id=$sessionId")
            .get()
            .build()
        val result: Result<YoloStatusResponse> = executeRequest(request)
        result.map { it.yoloEnabled }
    }

    suspend fun setYoloStatus(baseUrl: String, sessionId: String, enabled: Boolean): Result<Boolean> = withContext(Dispatchers.IO) {
        val body = json.encodeToString(YoloToggleRequest(sessionId, enabled)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url("$baseUrl/api/session/yolo")
            .post(body)
            .build()
        val result: Result<YoloStatusResponse> = executeRequest(request)
        result.map { it.yoloEnabled }
    }

    // ── Kanban Endpoints ──────────────────────────────────────────────────────

    suspend fun getKanbanBoards(baseUrl: String): Result<KanbanBoardsResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/kanban/boards")
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun getKanbanBoard(baseUrl: String, board: String? = null): Result<KanbanBoardResponse> = withContext(Dispatchers.IO) {
        val url = if (board != null) "$baseUrl/api/kanban/board?board=$board" else "$baseUrl/api/kanban/board"
        val request = Request.Builder()
            .url(url)
            .get()
            .build()
        executeRequest(request)
    }

    suspend fun switchKanbanBoard(baseUrl: String, slug: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/kanban/boards/$slug/switch")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        executeEmptyResponse(request)
    }

    suspend fun createKanbanTask(baseUrl: String, req: KanbanCreateTaskRequest, board: String? = null): Result<KanbanTaskResponse> = withContext(Dispatchers.IO) {
        val url = if (board != null) "$baseUrl/api/kanban/tasks?board=$board" else "$baseUrl/api/kanban/tasks"
        val payload = buildJsonObject {
            put("title", req.title)
            req.body?.let { put("body", it) }
            req.status?.let { put("status", it) }
            put("priority", req.priority)
            req.assignee?.let { put("assignee", it) }
        }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun updateKanbanTask(baseUrl: String, taskId: String, req: KanbanUpdateTaskRequest, board: String? = null): Result<KanbanTaskResponse> = withContext(Dispatchers.IO) {
        val url = if (board != null) "$baseUrl/api/kanban/tasks/$taskId/patch?board=$board" else "$baseUrl/api/kanban/tasks/$taskId/patch"
        val payload = buildJsonObject {
            req.title?.let { put("title", it) }
            req.body?.let { put("body", it) }
            req.status?.let { put("status", it) }
            req.priority?.let { put("priority", it) }
            req.assignee?.let { put("assignee", it) }
            req.reason?.let { put("reason", it) }
        }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun blockKanbanTask(baseUrl: String, taskId: String, reason: String = "Blocked via Mobile App", board: String? = null): Result<KanbanTaskResponse> = withContext(Dispatchers.IO) {
        val url = if (board != null) "$baseUrl/api/kanban/tasks/$taskId/block?board=$board" else "$baseUrl/api/kanban/tasks/$taskId/block"
        val body = json.encodeToString(KanbanBlockTaskRequest(reason)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun unblockKanbanTask(baseUrl: String, taskId: String, board: String? = null): Result<KanbanTaskResponse> = withContext(Dispatchers.IO) {
        val url = if (board != null) "$baseUrl/api/kanban/tasks/$taskId/unblock?board=$board" else "$baseUrl/api/kanban/tasks/$taskId/unblock"
        val body = "{}".toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()
        executeRequest(request)
    }

    suspend fun archiveKanbanTask(baseUrl: String, taskId: String, board: String? = null): Result<KanbanTaskResponse> = withContext(Dispatchers.IO) {
        updateKanbanTask(baseUrl, taskId, KanbanUpdateTaskRequest(status = "archived"), board)
    }

    suspend fun dispatchKanban(baseUrl: String, board: String? = null): Result<KanbanDispatchResponse> = withContext(Dispatchers.IO) {
        val url = if (board != null) "$baseUrl/api/kanban/dispatch?board=$board" else "$baseUrl/api/kanban/dispatch"
        val request = Request.Builder()
            .url(url)
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        executeRequest(request)
    }

    val DEFAULT_BUILTIN_COMMANDS = listOf(
        CommandInfo(name = "/restart", description = "Redémarrer la passerelle et recharger secrets et configuration"),
        CommandInfo(name = "/help", description = "Afficher l'aide et les commandes disponibles"),
        CommandInfo(name = "/clear", description = "Effacer l'historique de la conversation"),
        CommandInfo(name = "/model", description = "Changer ou afficher le modèle actuel"),
        CommandInfo(name = "/skills", description = "Lister les compétences actives du profil"),
        CommandInfo(name = "/memory", description = "Consulter et éditer la mémoire persistante"),
        CommandInfo(name = "/workspace", description = "Changer ou consulter le dossier de travail"),
        CommandInfo(name = "/undo", description = "Annuler le dernier tour de conversation"),
        CommandInfo(name = "/reasoning", description = "Afficher ou basculer l'effort de raisonnement"),
        CommandInfo(name = "/goal", description = "Gérer les objectifs et tâches de fond"),
        CommandInfo(name = "/new", description = "Démarrer une nouvelle session propre")
    )

    suspend fun getCommands(baseUrl: String): Result<List<CommandInfo>> = withContext(Dispatchers.IO) {
        val endpoints = listOf("$baseUrl/api/commands", "$baseUrl/api/command", "$baseUrl/commands")
        for (url in endpoints) {
            val request = Request.Builder().url(url).get().build()
            try {
                okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bodyString = response.body?.string() ?: ""
                        val element = json.parseToJsonElement(bodyString)
                        val fetchedList = when (element) {
                            is JsonArray -> {
                                element.mapNotNull { item ->
                                    try {
                                        json.decodeFromJsonElement<CommandInfo>(item)
                                    } catch (e: Exception) {
                                        null
                                    }
                                }
                            }
                            is JsonObject -> {
                                if (element.containsKey("commands") && element["commands"] is JsonArray) {
                                    json.decodeFromJsonElement<CommandsResponse>(element).commands
                                } else {
                                    element.map { (key, value) ->
                                        val cmdName = if (key.startsWith("/")) key else "/$key"
                                        if (value is JsonObject) {
                                            val desc = value["description"]?.jsonPrimitive?.content ?: ""
                                            val usage = value["usage"]?.jsonPrimitive?.content
                                            val cliOnly = value["cli_only"]?.jsonPrimitive?.booleanOrNull ?: false
                                            CommandInfo(name = cmdName, description = desc, usage = usage, cliOnly = cliOnly)
                                        } else {
                                            CommandInfo(name = cmdName, description = value.jsonPrimitive.content)
                                        }
                                    }
                                }
                            }
                            else -> emptyList()
                        }
                        if (fetchedList.isNotEmpty()) {
                            val fetchedNames = fetchedList.map { it.name.lowercase() }.toSet()
                            val merged = fetchedList.toMutableList()
                            for (builtin in DEFAULT_BUILTIN_COMMANDS) {
                                if (!fetchedNames.contains(builtin.name.lowercase())) {
                                    merged.add(builtin)
                                }
                            }
                            return@withContext Result.success(merged.sortedBy { it.name })
                        }
                    }
                }
            } catch (e: Exception) {
                // Try next endpoint
            }
        }
        Result.success(DEFAULT_BUILTIN_COMMANDS)
    }

    suspend fun restartGateway(baseUrl: String, profile: String? = null): Result<GatewayRestartResponse> = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            profile?.let { put("profile", it) }
        }
        val endpoints = listOf("$baseUrl/api/gateway/restart", "$baseUrl/api/profile/restart")
        for (url in endpoints) {
            val request = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            try {
                okHttpClient.newCall(request).execute().use { response ->
                    val bodyString = response.body?.string() ?: ""
                    if (response.isSuccessful) {
                        val parsed = try {
                            json.decodeFromString<GatewayRestartResponse>(bodyString)
                        } catch (e: Exception) {
                            GatewayRestartResponse(ok = true, message = "Passerelle redémarrée")
                        }
                        return@withContext Result.success(parsed)
                    }
                }
            } catch (e: Exception) {
                // Try next
            }
        }
        Result.failure(IOException("Impossible d'appeler /api/gateway/restart sur le serveur"))
    }

    suspend fun getGatewayStatus(baseUrl: String, profile: String? = null): Result<GatewayStatusResponse> = withContext(Dispatchers.IO) {
        val url = if (profile != null) "$baseUrl/api/gateway/status?profile=$profile" else "$baseUrl/api/gateway/status"
        val request = Request.Builder().url(url).get().build()
        executeRequest(request)
    }

    private inline fun <reified T> executeRequest(request: Request, client: OkHttpClient = okHttpClient): Result<T> {
        return try {
            val result: T = executeRequestInternal(request, client)
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @PublishedApi
    internal inline fun <reified T> executeRequestInternal(request: Request, client: OkHttpClient = okHttpClient): T {
        client.newCall(request).execute().use { response ->
            val bodyString = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: $bodyString")
            }
            return json.decodeFromString<T>(bodyString)
        }
    }

    private fun executeEmptyResponse(request: Request): Result<Boolean> {
        return try {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val body = response.body?.string() ?: ""
                    Result.failure(IOException("HTTP ${response.code}: $body"))
                } else {
                    Result.success(true)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
