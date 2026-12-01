@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
package com.example.hermes.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.*

// ── Profile Models ──────────────────────────────────────────────────────────

@Serializable
data class ProfileInfo(
    val name: String,
    val path: String? = null,
    @SerialName("is_default") val isDefault: Boolean = false,
    @SerialName("is_active") val isActive: Boolean = false,
    @SerialName("gateway_running") val gatewayRunning: Boolean = false,
    val model: String? = null,
    val provider: String? = null,
    @SerialName("has_env") val hasEnv: Boolean = false,
    @SerialName("skill_count") val skillCount: Int = 0
)

@Serializable
data class ProfilesResponse(
    val profiles: List<ProfileInfo> = emptyList(),
    val active: String = "default"
)

@Serializable
data class ActiveProfileResponse(
    val name: String,
    val path: String? = null
)

@Serializable
data class SwitchProfileRequest(
    val name: String
)

@Serializable
data class SwitchProfileResponse(
    val ok: Boolean = false,
    val active: String? = null,
    @SerialName("hermes_home") val hermesHome: String? = null,
    val error: String? = null
)

@Serializable
data class CreateProfileRequest(
    val name: String,
    @SerialName("clone_from") val cloneFrom: String? = null,
    @SerialName("clone_config") val cloneConfig: Boolean = true,
    @SerialName("default_model") val defaultModel: String? = null,
    @SerialName("model_provider") val modelProvider: String? = null,
    @SerialName("api_key") val apiKey: String? = null,
    @SerialName("base_url") val baseUrl: String? = null
)

@Serializable
data class CreateProfileResponse(
    val ok: Boolean = false,
    val profile: ProfileInfo? = null,
    val error: String? = null
)

@Serializable
data class DeleteProfileRequest(
    val name: String
)

@Serializable
data class DeleteProfileResponse(
    val ok: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

// ── Provider & Environment Variables Models ───────────────────────────────

@Serializable
data class ProviderInfo(
    val id: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("has_key") val hasKey: Boolean = false,
    val configurable: Boolean = true,
    @SerialName("key_source") val keySource: String = "none",
    @Serializable(with = FlexibleStringListSerializer::class)
    val models: List<String> = emptyList(),
    @SerialName("is_oauth") val isOAuth: Boolean = false,
    @SerialName("models_total") val modelsTotal: Int = 0,
    @SerialName("auth_error") val authError: String? = null
)

@Serializable(with = FlexibleProvidersResponseSerializer::class)
data class ProvidersResponse(
    val providers: List<ProviderInfo> = emptyList(),
    @SerialName("active_profile") val activeProfile: String? = null
)

@Serializable
data class SetProviderKeyRequest(
    val provider: String,
    @SerialName("api_key") val apiKey: String? = null
)

@Serializable
data class ProviderKeyResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val message: String? = null
)

@Serializable
data class ProfileEnvEntry(
    val key: String,
    val value: String = "",
    @SerialName("has_value") val hasValue: Boolean = true
)

@Serializable
data class ProfileEnvResponse(
    val ok: Boolean = true,
    val profile: String = "",
    @SerialName("env_path") val envPath: String = "",
    val env: Map<String, String> = emptyMap(),
    val entries: List<ProfileEnvEntry> = emptyList(),
    val error: String? = null,
    val isFallback: Boolean = false
)

@Serializable
data class SetProfileEnvVarRequest(
    val key: String,
    val value: String? = null
)

@Serializable
data class SetProfileEnvVarResponse(
    val ok: Boolean = false,
    val key: String? = null,
    val action: String? = null,
    val error: String? = null
)

object FlexibleProvidersResponseSerializer : KSerializer<ProvidersResponse> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleProvidersResponse", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): ProvidersResponse {
        return if (decoder is JsonDecoder) {
            val json = decoder.json
            when (val element = decoder.decodeJsonElement()) {
                is JsonObject -> {
                    val provArray = element["providers"] as? JsonArray
                    val providersList = provArray?.mapNotNull { item ->
                        try {
                            json.decodeFromJsonElement<ProviderInfo>(item)
                        } catch (e: Exception) {
                            null
                        }
                    } ?: emptyList()
                    val activeProfile = (element["active_profile"] as? JsonPrimitive)?.content
                    ProvidersResponse(providers = providersList, activeProfile = activeProfile)
                }
                is JsonArray -> {
                    val providersList = element.mapNotNull { item ->
                        try {
                            json.decodeFromJsonElement<ProviderInfo>(item)
                        } catch (e: Exception) {
                            null
                        }
                    }
                    ProvidersResponse(providers = providersList)
                }
                else -> ProvidersResponse()
            }
        } else {
            ProvidersResponse()
        }
    }

    override fun serialize(encoder: Encoder, value: ProvidersResponse) {
        val json = buildJsonObject {
            put("providers", buildJsonArray {
                value.providers.forEach { prov ->
                    add(buildJsonObject {
                        put("id", JsonPrimitive(prov.id))
                        put("display_name", JsonPrimitive(prov.displayName))
                        put("has_key", JsonPrimitive(prov.hasKey))
                        put("configurable", JsonPrimitive(prov.configurable))
                        put("key_source", JsonPrimitive(prov.keySource))
                        put("is_oauth", JsonPrimitive(prov.isOAuth))
                        put("models_total", JsonPrimitive(prov.modelsTotal))
                    })
                }
            })
            value.activeProfile?.let { put("active_profile", JsonPrimitive(it)) }
        }
        if (encoder is JsonEncoder) {
            encoder.encodeJsonElement(json)
        } else {
            encoder.encodeString(value.providers.size.toString())
        }
    }
}

// ── Workspace & File Models ─────────────────────────────────────────────────

// ── Skills Models ──────────────────────────────────────────────────────────

@Serializable
data class SkillSummary(
    val name: String,
    val description: String = "",
    val category: String? = null
)

@Serializable
data class SkillsResponse(
    val skills: List<SkillSummary> = emptyList(),
    val categories: List<String> = emptyList(),
    val count: Int = 0
)

@Serializable
data class SkillDetailResponse(
    val name: String? = null,
    val description: String? = null,
    val content: String = "",
    val path: String? = null,
    /** Files beside SKILL.md, by kind ("references", "templates", "assets", "scripts"). */
    @SerialName("linked_files") val linkedFiles: Map<String, List<String>>? = null
)

@Serializable
data class SaveSkillRequest(
    val name: String,
    val content: String,
    val category: String? = null
)

@Serializable
data class DeleteSkillRequest(
    val name: String
)

// ── Memory Models ──────────────────────────────────────────────────────────

@Serializable
data class MemoryResponse(
    val memory: String = "",
    val user: String = "",
    val soul: String = "",
    @SerialName("memory_path") val memoryPath: String? = null,
    @SerialName("user_path") val userPath: String? = null,
    @SerialName("soul_path") val soulPath: String? = null
)

@Serializable
data class SaveMemoryRequest(
    val section: String, // "memory", "user", "soul"
    val content: String
)

// ── Workspaces Models ──────────────────────────────────────────────────────

@Serializable
data class WorkspaceInfo(
    val name: String,
    val path: String,
    val default: Boolean = false
)

@Serializable
data class WorkspacesResponse(
    val workspaces: List<WorkspaceInfo> = emptyList(),
    val last: String? = null
)

@Serializable
data class AddWorkspaceRequest(
    val path: String,
    val name: String? = null
)

@Serializable
data class RemoveWorkspaceRequest(
    val path: String
)

@Serializable
data class DirectoryEntry(
    val name: String,
    val path: String,
    @SerialName("is_dir") val isDir: Boolean = false,
    /** "file", "dir" or "symlink". */
    val type: String? = null,
    val size: Long = 0,
    val modified: Double = 0.0
)

@Serializable
data class FileContentResponse(val path: String, val content: String = "")

@Serializable
data class DirectoryListingResponse(
    val entries: List<DirectoryEntry> = emptyList(),
    val path: String = "."
)

@Serializable
data class UploadResponse(
    val filename: String,
    val path: String,
    val size: Long = 0,
    val mime: String = "application/octet-stream",
    @SerialName("is_image") val isImage: Boolean = false
)

// ── YOLO Mode Models ───────────────────────────────────────────────────────

@Serializable
data class YoloStatusResponse(
    @SerialName("yolo_enabled") val yoloEnabled: Boolean = false,
    val ok: Boolean? = null,
    val error: String? = null
)

@Serializable
data class YoloToggleRequest(
    @SerialName("session_id") val sessionId: String,
    val enabled: Boolean
)

// ── Session Recovery & Search Models ────────────────────────────────────────

@Serializable
data class SessionSearchResponse(
    val sessions: List<SessionSummary> = emptyList()
)

@Serializable
data class SessionRepairResponse(
    val ok: Boolean = false,
    val clean: Boolean = false,
    val findings: List<String> = emptyList(),
    val repairs: List<String> = emptyList()
)

// ── Kanban Models ──────────────────────────────────────────────────────────

@Serializable
data class KanbanTask(
    val id: String,
    val title: String = "",
    val body: String? = null,
    val status: String = "todo",
    val priority: Int = 0,
    val assignee: String? = null,
    val tenant: String? = null,
    @Serializable(with = FlexibleAgeSecondsSerializer::class)
    @SerialName("age_seconds") val ageSeconds: Double? = null,
    @Serializable(with = FlexibleAgeSecondsSerializer::class)
    val progress: Double? = null,
    @SerialName("link_counts") val linkCounts: Map<String, Int>? = emptyMap(),
    @SerialName("comment_count") val commentCount: Int = 0
)

@Serializable
data class KanbanColumn(
    val name: String,
    val tasks: List<KanbanTask> = emptyList()
)

@Serializable
data class KanbanBoardResponse(
    val columns: List<KanbanColumn> = emptyList(),
    val tenants: List<String> = emptyList(),
    val assignees: List<String> = emptyList(),
    @SerialName("latest_event_id") val latestEventId: Int = 0,
    val changed: Boolean = true,
    @SerialName("read_only") val readOnly: Boolean = false
)

@Serializable
data class KanbanBoardMeta(
    val slug: String,
    val name: String? = null,
    val description: String? = null,
    @SerialName("is_current") val isCurrent: Boolean = false,
    val total: Int = 0
)

@Serializable
data class KanbanBoardsResponse(
    val boards: List<KanbanBoardMeta> = emptyList(),
    val current: String? = "default",
    @SerialName("read_only") val readOnly: Boolean = false
)

@Serializable
data class KanbanCreateTaskRequest(
    val title: String,
    val body: String? = null,
    val status: String? = null,
    val priority: Int = 0,
    val assignee: String? = null
)

@Serializable
data class KanbanUpdateTaskRequest(
    val title: String? = null,
    val body: String? = null,
    val status: String? = null,
    val priority: Int? = null,
    val assignee: String? = null,
    val reason: String? = null
)

@Serializable
data class KanbanTaskResponse(
    val task: KanbanTask? = null,
    @SerialName("read_only") val readOnly: Boolean = false
)

@Serializable
data class KanbanBlockTaskRequest(
    val reason: String = "Blocked via Mobile App"
)

@Serializable
data class KanbanDispatchResponse(
    val spawned: Int = 0,
    val message: String? = null
)

// ── Slash Commands & Gateway Lifecycle Models ───────────────────────────────

@Serializable
data class CommandInfo(
    val name: String,
    val description: String = "",
    val usage: String? = null,
    val args: String? = null,
    @SerialName("cli_only") val cliOnly: Boolean = false
)

@Serializable
data class CommandsResponse(
    val commands: List<CommandInfo> = emptyList()
)

@Serializable
data class GatewayRestartRequest(
    val profile: String? = null
)

@Serializable
data class GatewayRestartResponse(
    val ok: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val status: String? = null
)

@Serializable
data class GatewayStatusResponse(
    val ok: Boolean = false,
    val running: Boolean = false,
    val pid: Int? = null,
    val profile: String? = null,
    val error: String? = null
)


