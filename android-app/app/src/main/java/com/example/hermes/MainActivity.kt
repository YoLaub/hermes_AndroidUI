package com.example.hermes

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.example.hermes.core.notice.AgentNotifier
import com.example.hermes.theme.HermesTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    // A recreated activity gets its old intent again: only a fresh one is a tap.
    if (savedInstanceState == null) openFrom(intent)
    enableEdgeToEdge()
    setContent {
      HermesTheme { Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainNavigation() } }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    openFrom(intent)
  }

  private fun openFrom(intent: Intent?) {
    AgentNotifier.targetOf(intent)?.let { (application as HermesApp).container.noticeTarget.value = it }
  }
}
