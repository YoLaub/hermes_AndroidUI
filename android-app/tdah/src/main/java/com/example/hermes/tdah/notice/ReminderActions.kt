package com.example.hermes.tdah.notice

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.example.hermes.tdah.MainActivity
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.data.TdahSettings
import com.example.hermes.tdah.remind.ReminderAction
import com.example.hermes.tdah.remind.ReminderActions
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * A reminder's « Faire » or « Reporter » (spec §8.1): the item's state changes through POST /items/:id/state, as the
 * person. An activity with no window rather than a receiver: when the change cannot be made (no network, no token,
 * the relay refuses), it opens the app on Now instead of failing silently, which Android lets only an activity do.
 * The reminder goes away either way.
 */
class ReminderActionActivity : Activity() {
    private val scope: CoroutineScope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val itemId = intent.getStringExtra(EXTRA_ITEM)
        val action = intent.getStringExtra(EXTRA_ACTION)?.let { name -> ReminderAction.entries.find { it.name == name } }
        val change = action?.let { ReminderActions.change(it, LocalDate.now()) }
        if (itemId == null || change == null) return finish()
        NotificationManagerCompat.from(this).cancel(ReminderWorker.notificationId(itemId))
        scope.launch {
            val connection = runCatching { TdahSettings(applicationContext).connection() }.getOrNull()
            val token = connection?.tdahToken
            val after = ReminderActions.before(online(), token != null) ?: ReminderActions.after(runCatching {
                TdahApi(connection!!.relayUrl, token!!).setState(itemId, change.state, null, change.postponedUntil)
            }.onFailure { Log.w(TAG, "event=reminder_action_failed reason=${it.javaClass.simpleName}") })
            if (after == ReminderActions.After.OpenApp) startActivity(MainActivity.openNow(this@ReminderActionActivity))
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun online(): Boolean {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        private const val TAG = "ReminderAction"
        private const val EXTRA_ITEM = "item_id"
        private const val EXTRA_ACTION = "action"

        fun intent(context: Context, itemId: String, action: ReminderAction): PendingIntent {
            val intent = Intent(context, ReminderActionActivity::class.java)
                .putExtra(EXTRA_ITEM, itemId).putExtra(EXTRA_ACTION, action.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            // One request code per item and action: otherwise every reminder would carry the last one's extras.
            return PendingIntent.getActivity(context, "$itemId:${action.name}".hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

/** « Pas aujourd’hui »: no more reminders until the next day; nothing is written on the relay. */
class ReminderPauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(EXTRA_ITEM)?.let { NotificationManagerCompat.from(context).cancel(ReminderWorker.notificationId(it)) }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                TdahSettings(context.applicationContext).editReminderMemory { it.pause(LocalDate.now()) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val EXTRA_ITEM = "item_id"

        fun intent(context: Context, itemId: String): PendingIntent =
            PendingIntent.getBroadcast(context, "$itemId:pause".hashCode(),
                Intent(context, ReminderPauseReceiver::class.java).putExtra(EXTRA_ITEM, itemId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
