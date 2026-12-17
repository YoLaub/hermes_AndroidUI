package com.example.hermes.tdah.notice

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.hermes.tdah.MainActivity
import com.example.hermes.tdah.R
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.data.TdahSettings
import com.example.hermes.tdah.offline.SnapshotStore
import com.example.hermes.tdah.remind.Reminder
import com.example.hermes.tdah.remind.ReminderAction
import com.example.hermes.tdah.remind.ReminderData
import com.example.hermes.tdah.remind.ReminderPlanner
import com.example.hermes.tdah.remind.ReminderSource
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The reminders at the point of performance (spec §8.1): reads the relay (the last snapshot when it does not answer),
 * asks [ReminderPlanner] what is due now, posts it on the « Rappels » channel and remembers it, then sets the alarm for
 * the next chosen time. Runs every 15 minutes, and at that alarm. A failure is never announced.
 */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = lock.withLock { check(applicationContext); Result.success() }

    private suspend fun check(context: Context) {
        val settings = TdahSettings(context)
        val prefs = settings.reminderSettings()
        val connection = runCatching { settings.connection() }.getOrNull()
        val token = connection?.tdahToken
        if (!prefs.enabled || connection == null || token == null) return ReminderAlarm.set(context, null)
        val fresh = runCatching {
            val api = TdahApi(connection.relayUrl, token)
            ReminderData(api.items(state = "open"), api.home().nextAction?.item)
        }.onFailure { Log.w(TAG, "event=reminder_relay_failed reason=${it.javaClass.simpleName}") }
        val data = ReminderSource.choose(fresh) {
            val store = SnapshotStore(context.filesDir)
            ReminderSource.fromSnapshots(store.now(), store.overview())
        } ?: return ReminderAlarm.set(context, null)
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val lastOpened = settings.appOpenedAt()?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zone) }
        val due = ReminderPlanner.plan(now, data.items, data.nextAction, lastOpened, prefs, settings.reminderMemory())
        if (due.isNotEmpty() && canPost(context)) {
            for (reminder in due) {
                if (!post(context, reminder)) break
                settings.editReminderMemory { it.withSent(now.toLocalDate(), reminder) }
            }
        }
        ReminderAlarm.set(context, ReminderPlanner.nextChosenTime(now, data.items, prefs, settings.reminderMemory()))
    }

    companion object {
        private const val TAG = "ReminderCheck"
        private const val WORK = "reminder-check"
        private const val WORK_NOW = "reminder-now"
        private const val CHANNEL = "reminders"
        /** The periodic check and the alarm's run never plan at the same time (no reminder sent twice). */
        private val lock = Mutex()

        /** One notification per item: a later trigger replaces its earlier reminder. */
        fun notificationId(itemId: String): Int = "reminder:$itemId".hashCode()

        /**
         * Keeps one check every 15 minutes (WorkManager's shortest), without network: offline it reads the snapshot.
         * Calling again changes nothing.
         */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** One check now: at a chosen time's alarm, or after the settings changed. */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<ReminderWorker>().build())
        }

        /** False when notifications are not allowed: nothing shows and nothing counts as sent. */
        private fun canPost(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.reminders_channel),
                    NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.reminders_channel_description)
                })
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        private fun post(context: Context, reminder: Reminder): Boolean {
            val id = notificationId(reminder.itemId)
            val open = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_NOW, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val tap = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_reminder_notification)
                .setContentTitle(reminder.title)
                .setContentText(reminder.text)
                .setContentIntent(tap)
                .addAction(0, context.getString(R.string.reminder_action_done),
                    ReminderActionActivity.intent(context, reminder.itemId, ReminderAction.Done))
                .addAction(0, context.getString(R.string.reminder_action_postpone),
                    ReminderActionActivity.intent(context, reminder.itemId, ReminderAction.Postpone))
                .addAction(0, context.getString(R.string.reminder_action_pause), ReminderPauseReceiver.intent(context, reminder.itemId))
                .setAutoCancel(true)
                .build()
            return try {
                NotificationManagerCompat.from(context).notify(id, notification)
                true
            } catch (e: SecurityException) {
                Log.w(TAG, "event=reminder_refused")
                false
            }
        }
    }
}

/**
 * The alarm of the next chosen time (spec §8.1: « as exactly as Android allows »): an exact alarm when the app may set
 * one (always before Android 12; after, once the person allowed « Alarmes et rappels »); otherwise none, and the
 * 15-minute check sends it.
 */
object ReminderAlarm {
    fun set(context: Context, at: LocalDateTime?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(context, 0, Intent(context, ReminderAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (at == null || !canBeExact(context)) {
            alarms.cancel(pending)
            return
        }
        val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
        } catch (e: SecurityException) {
            // The permission was withdrawn just now: the periodic check still sends it.
            Log.w("ReminderAlarm", "event=exact_alarm_refused")
        }
    }

    fun canBeExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
}

/** A chosen time is reached: one check now. */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReminderWorker.runNow(context)
    }
}
