package com.example.hermes.core.notice

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.hermes.HermesApp
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Asks the server, every 15 minutes at best, whether an agent waits or a job has finished. Nothing is pushed to the
 * phone, so Android may delay it further. A failed check is never announced: the next one catches up.
 */
class AgentCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as HermesApp
        val repository = app.container.repository
        val preferences = app.container.preferences
        repository.restoreSessionCookie()

        val jobs = repository.getAllCrons()
        val sessions = repository.getAllSessions()
        val errors = listOfNotNull(jobs.exceptionOrNull(), sessions.exceptionOrNull())
        errors.forEach { Log.w(TAG, "event=check_failed reason=${it.javaClass.simpleName}") }
        if (errors.any(AgentNotice::isLoginRejected)) {
            // Scheduled again when the user signs in.
            WorkManager.getInstance(applicationContext).cancelUniqueWork(WORK)
            return Result.success()
        }

        val open = if (app.isVisible) preferences.lastSessionId.first() else null
        val check = AgentNotice.check(jobs.getOrNull()?.jobs, sessions.getOrNull()?.sessions,
            AgentNotice.decode(preferences.agentNotices.first()), open)
        val notifier = AgentNotifier(applicationContext)
        check.withdrawn.forEach(notifier::withdraw)
        // With notifications refused, finished jobs count as seen: allowing them later must not release a pile.
        val posted = if (notifier.canPost()) check.notices.filter(notifier::post) else check.notices.filter { !it.waiting }
        preferences.setAgentNotices(AgentNotice.encode(check.remembered(posted.map { it.key }.toSet())))
        Log.i(TAG, "event=checked notices=${check.notices.size} posted=${posted.size}")
        return Result.success()
    }

    companion object {
        private const val TAG = "AgentCheck"
        private const val WORK = "agent-check"

        /** Keeps one periodic check; calling again changes nothing. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<AgentCheckWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
