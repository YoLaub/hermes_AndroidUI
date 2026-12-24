package com.example.hermes.core.notice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.hermes.MainActivity
import com.example.hermes.R

/** Shows and withdraws the agents' notices, and reads back what a tap asks to open. */
class AgentNotifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
        return manager.areNotificationsEnabled()
    }

    fun withdraw(key: String) = manager.cancel(key, ID)

    /** Returns whether it was handed to Android. */
    fun post(notice: AgentNotice.Notice): Boolean {
        createChannels()
        val channel = if (notice.waiting) CHANNEL_WAITING else CHANNEL_JOBS
        val tap = PendingIntent.getActivity(context, notice.key.hashCode(), intentFor(notice.target),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun builder(title: String) = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_agent_notification)
            .setContentTitle(title)
            .setContentIntent(tap)
            .setAutoCancel(true)
        // A locked screen says that something waits, never which conversation or job (PROACTIVITY_SPEC.md §5).
        val locked: Notification = builder(context.getString(R.string.notice_locked)).build()
        val notification = builder(notice.title)
            .setContentText(notice.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
            .setPriority(if (notice.waiting) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(locked)
            .build()
        return try {
            manager.notify(notice.key, ID, notification)
            true
        } catch (e: SecurityException) {
            // The permission was withdrawn since canPost().
            Log.w("AgentNotifier", "event=notice_refused")
            false
        }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannel(NotificationChannel(CHANNEL_WAITING,
            context.getString(R.string.notice_channel_waiting), NotificationManager.IMPORTANCE_HIGH))
        system.createNotificationChannel(NotificationChannel(CHANNEL_JOBS,
            context.getString(R.string.notice_channel_jobs), NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun intentFor(target: NoticeTarget): Intent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        when (target) {
            is NoticeTarget.Conversation -> intent.putExtra(EXTRA_SESSION, target.sessionId).putExtra(EXTRA_PROFILE, target.profile)
            is NoticeTarget.Job -> intent.putExtra(EXTRA_JOB, target.jobId).putExtra(EXTRA_PROFILE, target.profile)
                .putExtra(EXTRA_JOB_NAME, target.name)
        }
        return intent
    }

    companion object {
        private const val ID = 5001
        private const val CHANNEL_WAITING = "agent_waiting"
        private const val CHANNEL_JOBS = "agent_jobs"
        private const val EXTRA_SESSION = "notice_session"
        private const val EXTRA_JOB = "notice_job"
        private const val EXTRA_JOB_NAME = "notice_job_name"
        private const val EXTRA_PROFILE = "notice_profile"

        fun targetOf(intent: Intent?): NoticeTarget? {
            if (intent == null) return null
            val profile = intent.getStringExtra(EXTRA_PROFILE)
            return NoticeTarget.conversation(intent.getStringExtra(EXTRA_SESSION), profile)
                ?: NoticeTarget.job(intent.getStringExtra(EXTRA_JOB), profile, intent.getStringExtra(EXTRA_JOB_NAME))
        }
    }
}
