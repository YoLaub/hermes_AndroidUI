package com.example.hermes.tdah.notice

import android.Manifest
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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.hermes.tdah.MainActivity
import com.example.hermes.tdah.R
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.data.TdahSettings
import java.util.concurrent.TimeUnit

/**
 * Every few hours, reads the projects from the relay and announces each mission that needs a decision or is blocked,
 * once per (status, reason) (spec §8). The phone fetches; nothing is pushed to it, so a notice can come a few hours
 * late. A failure is never announced: the check ends quietly; WorkManager tries again later, except after a rejected
 * token.
 */
class MissionCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val settings = TdahSettings(applicationContext)
        val connection = runCatching { settings.connection() }.getOrNull() ?: return Result.success()
        val token = connection.tdahToken ?: return Result.success()
        val projects = runCatching { TdahApi(connection.relayUrl, token).projects() }
            .getOrElse { error ->
                Log.w(TAG, "event=mission_check_failed reason=${error.javaClass.simpleName}")
                return when (MissionNotice.afterFailure(error)) {
                    MissionNotice.AfterFailure.Stop -> Result.success()
                    MissionNotice.AfterFailure.Retry -> Result.retry()
                }
            }
        val check = MissionNotice.check(projects, MissionNotice.decode(settings.notifiedMissions()))
        // Saved first (missions that left are forgotten), then after each post, so a later failure keeps the earlier.
        val posted = mutableSetOf<String>()
        settings.saveNotifiedMissions(MissionNotice.encode(check.remembered(posted)))
        // Cancelling needs no permission; a notice already dismissed is simply not there.
        val shown = NotificationManagerCompat.from(applicationContext)
        check.withdrawn.forEach { shown.cancel(notificationId(it)) }
        if (check.notices.isEmpty() || !canPost(applicationContext)) return Result.success()
        for (notice in check.notices) {
            if (!post(applicationContext, notice)) break
            posted += notice.missionId
            settings.saveNotifiedMissions(MissionNotice.encode(check.remembered(posted)))
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "MissionCheck"
        private const val WORK = "mission-check"
        private const val CHANNEL = "missions"
        const val EXTRA_OPEN_MISSION = "open_mission"

        /** One notification id per mission: its next notice replaces it, and it can be withdrawn. */
        private fun notificationId(missionId: String): Int = missionId.hashCode()

        /** Keeps one periodic check (every 6 hours, as Budget's review notice, with network); calling again changes nothing. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MissionCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /**
         * False when notifications are not allowed: nothing shows, and the missions are announced at a later check.
         * Otherwise the « Missions » channel exists once this returns.
         */
        private fun canPost(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,
                context.getString(R.string.missions_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.missions_channel_description)
            })
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        /** One notification per mission, opening that mission; a mission's next notice replaces its last one. */
        private fun post(context: Context, notice: MissionNotice.Notice): Boolean {
            val id = notificationId(notice.missionId)
            val open = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_MISSION, notice.missionId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            // One request code per mission: otherwise every notice would carry the last mission's extra.
            val tap = PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_mission_notification)
                .setContentTitle(notice.title)
                .setContentText(notice.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
                .setContentIntent(tap)
                .addAction(0, context.getString(R.string.missions_notification_action), tap)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(id, notification)
            } catch (e: SecurityException) {
                // The permission was withdrawn between the check above and now: nothing shows, nothing crashes.
                Log.w(TAG, "event=mission_notice_refused")
                return false
            }
            return true
        }
    }
}
