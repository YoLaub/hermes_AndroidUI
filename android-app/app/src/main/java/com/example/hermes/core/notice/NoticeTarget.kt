package com.example.hermes.core.notice

/** What a notification opens. [profile] is the agent it belongs to; null leaves the current one. */
sealed interface NoticeTarget {
    data class Conversation(val sessionId: String, val profile: String?) : NoticeTarget
    data class Job(val jobId: String, val profile: String, val name: String) : NoticeTarget

    companion object {
        // The activity is exported: another app can send it these values, and they end up in requests to the server.
        private val ID = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,127}")

        private fun String?.isId() = this != null && ID.matches(this)

        fun conversation(sessionId: String?, profile: String?): Conversation? =
            if (sessionId.isId() && (profile == null || profile.isId())) Conversation(sessionId!!, profile) else null

        fun job(jobId: String?, profile: String?, name: String?): Job? =
            if (jobId.isId() && profile.isId()) Job(jobId!!, profile!!, name.orEmpty().take(120)) else null
    }
}
