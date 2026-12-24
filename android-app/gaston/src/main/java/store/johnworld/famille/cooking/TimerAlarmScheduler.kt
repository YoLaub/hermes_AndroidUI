package store.johnworld.famille.cooking

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Rings a cooking timer through the alarm manager, so it still sounds if the screen goes off or the
 * app is left. The alarm is set a few seconds after the timer's end: while the cooking screen is
 * open it announces the timer itself and cancels the alarm first, so the parent is not told twice.
 */
class TimerAlarmScheduler(private val context: Context) : TimerAlarms {
    override fun schedule(timer: CookingTimer, recipeTitle: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        CookingTimerNotifier.ensureChannel(context)
        val at = timer.endsAtMillis + ALARM_GRACE_MILLIS
        val pendingIntent = pending(timer, recipeTitle)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, at, pendingIntent)
        }
    }

    override fun ring() {
        // The sound of alarms, not of media: heard even with the music volume down.
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME) }.getOrNull() ?: return
        tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, RING_MILLIS)
        Handler(Looper.getMainLooper()).postDelayed(tone::release, RING_MILLIS + 200L)
    }

    override fun cancel(timer: CookingTimer) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pending(timer, ""))
    }

    private fun pending(timer: CookingTimer, recipeTitle: String): PendingIntent {
        val key = "${timer.id}-${timer.endsAtMillis}"
        val intent = Intent(context, CookingTimerReceiver::class.java).apply {
            action = ACTION_FIRE
            // Two alarms with the same action and data are the same alarm: make each timer's own.
            data = Uri.parse("gaston://cooking-timer/$key")
            putExtra(EXTRA_TITLE, recipeTitle)
            putExtra(EXTRA_SECONDS, timer.totalSeconds)
            putExtra(EXTRA_NOTIFICATION_ID, key.hashCode())
        }
        return PendingIntent.getBroadcast(
            context, key.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val ACTION_FIRE = "store.johnworld.famille.COOKING_TIMER"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SECONDS = "seconds"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
        private const val RING_MILLIS = 1_500
        const val ALARM_GRACE_MILLIS = 3_000L
    }
}
