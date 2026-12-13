package com.example.hermes.tdah

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.hermes.tdah.ui.TdahApp
import com.example.hermes.tdah.ui.theme.TdahTheme

class MainActivity : ComponentActivity() {
    private val vm: TdahViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent { TdahTheme { TdahApp(vm) } }
    }
}
