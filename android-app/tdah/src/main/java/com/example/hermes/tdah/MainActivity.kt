package com.example.hermes.tdah

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.hermes.tdah.notice.MissionCheckWorker
import com.example.hermes.tdah.ui.TdahApp
import com.example.hermes.tdah.ui.theme.TdahTheme

class MainActivity : ComponentActivity() {
    private val vm: TdahViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // As Budget's review notice, the check is kept scheduled; the permission is asked by the tabs (TdahApp).
        MissionCheckWorker.schedule(this)
        if (savedInstanceState == null) openFrom(intent)
        setContent { TdahTheme { TdahApp(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** A mission notice opens that mission's screen (#76). */
    private fun openFrom(intent: Intent?) {
        intent?.getStringExtra(MissionCheckWorker.EXTRA_OPEN_MISSION)?.let(vm::requestMission)
    }
}
