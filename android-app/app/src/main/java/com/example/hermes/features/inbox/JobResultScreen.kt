package com.example.hermes.features.inbox

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.hermes.R
import com.example.hermes.features.agent.Loading
import com.example.hermes.features.chat.components.MarkdownText
import com.example.hermes.theme.HermesColors
import com.example.hermes.ui.components.ScreenHeader
import com.example.hermes.ui.components.ServerErrorBox

/** The latest result of a scheduled job, opened from its notice. [load] gives its text, empty when there is none. */
@Composable
fun JobResultScreen(name: String, agentName: String, load: suspend () -> Result<String>, onBack: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Result<String>?>(null) }
    LaunchedEffect(attempt) {
        result = null
        result = load()
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(name.ifBlank { stringResource(R.string.job_result_title) }, subtitle = agentName, onBack = onBack)
        val shown = result
        val error = shown?.exceptionOrNull()
        when {
            shown == null -> Loading()
            error != null -> ServerErrorBox(error.message.orEmpty(), Modifier.padding(16.dp), onRetry = { attempt++ })
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                val text = shown.getOrThrow()
                if (text.isBlank()) Text(stringResource(R.string.job_result_empty), color = HermesColors.OnSurfaceVariant)
                else SelectionContainer { MarkdownText(text) }
            }
        }
    }
}
