package com.example.hermes.core.notice

import com.example.hermes.core.model.CronJob
import com.example.hermes.core.model.SessionSummary
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * What the background check announces (PROACTIVITY_SPEC.md §3.4): a scheduled job that finished with something to say,
 * and an agent that waits for the user. The phone remembers what it announced, so each is said once.
 */
object AgentNotice {
    data class Notice(val key: String, val target: NoticeTarget, val title: String, val text: String, val waiting: Boolean)

    /** [notices]: to post now. [withdrawn]: keys whose notification no longer has a reason to be there. */
    data class Check(
        val notices: List<Notice>,
        val withdrawn: List<String>,
        private val kept: Map<String, String>,
        private val fresh: Map<String, String>,
    ) {
        /** What to store: a notice missing from [posted] is tried again at the next check. */
        fun remembered(posted: Set<String>): Map<String, String> = kept + fresh.filterKeys { it in posted }
    }

    /** Present once the jobs have been read: before that, their last runs are old news. */
    private const val JOBS_READ = "jobs-read"
    private const val JOB = "job:"
    private const val WAIT = "wait:"

    /**
     * [jobs] or [sessions] null: that read failed, which says nothing, so nothing about it is announced or forgotten.
     * [memory] null: first check ever. [openSession]: the conversation on screen, where the request already shows.
     */
    fun check(jobs: List<CronJob>?, sessions: List<SessionSummary>?, memory: Map<String, String>?, openSession: String?): Check {
        val before = memory.orEmpty()
        val kept = mutableMapOf<String, String>()
        val fresh = mutableMapOf<String, String>()
        val notices = mutableListOf<Notice>()

        if (jobs == null) {
            kept += before.filterKeys { it.startsWith(JOB) || it == JOBS_READ }
        } else {
            kept[JOBS_READ] = "1"
            for (job in jobs) {
                val run = job.lastRunAt ?: continue
                val owner = job.ownerProfile ?: "default"
                val key = "$JOB$owner/${job.id}"
                val target = NoticeTarget.job(job.id, owner, job.name)
                val quiet = job.lastRunSilent || !job.toastNotifications || target == null
                if (quiet || before[key] == run || JOBS_READ !in before) {
                    kept[key] = run
                    continue
                }
                before[key]?.let { kept[key] = it }
                fresh[key] = run
                notices += jobNotice(key, target!!, job.lastStatus)
            }
        }

        if (sessions == null) {
            kept += before.filterKeys { it.startsWith(WAIT) }
        } else {
            for (session in sessions) {
                val kind = session.attention?.kind ?: continue
                if (session.sessionId == openSession) continue
                val target = NoticeTarget.conversation(session.sessionId, session.profile) ?: continue
                val key = WAIT + session.sessionId
                if (before[key] == kind) {
                    kept[key] = kind
                    continue
                }
                fresh[key] = kind
                notices += waitingNotice(key, target, kind, session.title)
            }
        }
        val withdrawn = before.keys.filter { it.startsWith(WAIT) && it !in kept && it !in fresh }
        return Check(notices, withdrawn, kept, fresh)
    }

    private fun jobNotice(key: String, target: NoticeTarget.Job, status: String?): Notice {
        val title = if (status == "error") "Une tâche a échoué" else "Une tâche est terminée"
        return Notice(key, target, title, target.name.ifBlank { "Touche pour voir le résultat" }, waiting = false)
    }

    private fun waitingNotice(key: String, target: NoticeTarget.Conversation, kind: String, title: String): Notice {
        val agent = target.profile?.replaceFirstChar { it.uppercase() }
        return Notice(key, target, if (kind == "approval") "Un agent attend ton accord" else "Un agent te pose une question",
            listOfNotNull(agent, title.takeIf { it.isNotBlank() }).joinToString(" · "), waiting = true)
    }

    /** A rejected login stays rejected until the user signs in again: checking further would only spin. */
    fun isLoginRejected(error: Throwable): Boolean = error.message?.startsWith("HTTP 401") == true

    private val serializer = MapSerializer(String.serializer(), String.serializer())

    fun encode(memory: Map<String, String>): String = Json.encodeToString(serializer, memory)

    fun decode(stored: String?): Map<String, String>? =
        stored?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }
}
