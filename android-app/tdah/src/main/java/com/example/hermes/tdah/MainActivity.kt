package com.example.hermes.tdah

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import com.example.hermes.tdah.data.TdahSettings
import com.example.hermes.tdah.notice.MissionCheckWorker
import com.example.hermes.tdah.notice.ReminderWorker
import com.example.hermes.tdah.ui.TdahApp
import com.example.hermes.tdah.ui.theme.TdahTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: TdahViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // As Budget's review notice, the check is kept scheduled; the permission is asked by the tabs (TdahApp).
        MissionCheckWorker.schedule(this)
        // The reminders at the point of performance (spec §8.1), with the same permission.
        ReminderWorker.schedule(this)
        if (savedInstanceState == null) openFrom(intent)
        setContent { TdahTheme { TdahApp(vm) } }
    }

    override fun onResume() {
        super.onResume()
        // The forgotten next action (spec §8.1) counts from the last time the app was in front.
        val now = System.currentTimeMillis()
        // A reminder time set since the last check gets its exact alarm now (spec §8.1). The check runs after the
        // opening time is saved, or it could send a « forgotten next action » reminder as the person opens the app.
        lifecycleScope.launch {
            TdahSettings(applicationContext).saveAppOpenedAt(now)
            ReminderWorker.runNow(this@MainActivity)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** A mission notice opens that mission's screen (#76); a reminder opens Now (spec §8.1). */
    private fun openFrom(intent: Intent?) {
        intent?.getStringExtra(MissionCheckWorker.EXTRA_OPEN_MISSION)?.let(vm::requestMission)
        if (intent?.getBooleanExtra(EXTRA_OPEN_NOW, false) == true) vm.requestNow()
    }

    companion object {
        const val EXTRA_OPEN_NOW = "open_now"

        /** The app on Now, brought to the front or started. */
        fun openNow(context: Context): Intent = Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_NOW, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
