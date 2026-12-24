package com.example.hermes.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A job an agent scheduled (GET /api/crons). Only the fields the agenda shows. */
@Serializable
data class CronJob(
    val id: String,
    val name: String? = null,
    val prompt: String = "",
    @SerialName("schedule_display") val scheduleDisplay: String? = null,
    val enabled: Boolean = true,
    val state: String? = null,
    /** ISO-8601 with an offset, or null when the job will not run again. */
    @SerialName("next_run_at") val nextRunAt: String? = null,
    /** null: the server's default profile runs it. */
    val profile: String? = null,
    /** The agent whose job list holds it, which may differ from the one that runs it. */
    @SerialName("owner_profile") val ownerProfile: String? = null,
    @SerialName("last_run_at") val lastRunAt: String? = null,
    @SerialName("last_status") val lastStatus: String? = null,
    /** The run ended with nothing to say. */
    @SerialName("last_run_silent") val lastRunSilent: Boolean = false,
    @SerialName("toast_notifications") val toastNotifications: Boolean = true,
)

/** GET /api/crons/output: the latest result files of one job, newest first. */
@Serializable
data class CronOutputResponse(val outputs: List<CronOutput> = emptyList())

@Serializable
data class CronOutput(val filename: String = "", val content: String = "")

@Serializable
data class CronsResponse(val jobs: List<CronJob> = emptyList())
