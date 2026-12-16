package com.example.hermes.tdah

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.example.hermes.tdah.notice.MissionCheckWorker
import com.example.hermes.tdah.ui.TdahApp
import com.example.hermes.tdah.ui.theme.TdahTheme

class MainActivity : ComponentActivity() {
    private val vm: TdahViewModel by viewModels()
    // Refused: the background check still runs and shows nothing (spec §8).
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // As Budget's review notice: the check is kept scheduled and the permission asked when the app opens.
        MissionCheckWorker.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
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
