package com.example.hermes.budget

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.example.hermes.budget.review.ReviewCheckWorker
import com.example.hermes.budget.ui.BudgetApp
import com.example.hermes.budget.ui.theme.BudgetTheme

class MainActivity : ComponentActivity() {
    private val vm: BudgetViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ReviewCheckWorker.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null) openFrom(intent)
        setContent { BudgetTheme { BudgetApp(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** The review notice opens the Bilan tab. */
    private fun openFrom(intent: Intent?) {
        if (intent?.getBooleanExtra(ReviewCheckWorker.EXTRA_OPEN_REVIEW, false) == true) vm.requestReviewTab()
    }
}
