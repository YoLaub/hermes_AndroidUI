package com.example.hermes.atelier

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.hermes.atelier.ui.AtelierApp
import com.example.hermes.atelier.ui.AtelierTheme

class MainActivity : ComponentActivity() {
    private val vm: AtelierViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AtelierTheme { AtelierApp(vm) } }
    }

    /** The network may be back, and an answer may have arrived. */
    override fun onStart() {
        super.onStart()
        vm.comeBack()
    }
}
