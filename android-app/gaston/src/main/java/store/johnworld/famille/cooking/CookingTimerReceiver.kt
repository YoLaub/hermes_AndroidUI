package store.johnworld.famille.cooking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Rings a cooking timer that ended while the app was away from the screen. */
class CookingTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TimerAlarmScheduler.ACTION_FIRE) return
        val title = intent.getStringExtra(TimerAlarmScheduler.EXTRA_TITLE) ?: return
        val seconds = intent.getIntExtra(TimerAlarmScheduler.EXTRA_SECONDS, 0)
        val notificationId = intent.getIntExtra(TimerAlarmScheduler.EXTRA_NOTIFICATION_ID, 0)
        CookingTimerNotifier.show(context, notificationId, title, seconds)
    }
}
