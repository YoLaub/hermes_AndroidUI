package com.example.hermes.budget.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.R
import com.example.hermes.budget.data.Connection
import com.example.hermes.budget.data.ConnectionForm
import com.example.hermes.budget.ui.theme.BudgetType

/** First launch (and later edits): where the WebUI and the relay are, the WebUI password, the budget token. */
@Composable
fun SetupScreen(initial: ConnectionForm, saving: Boolean, failure: String?, onSave: (Connection) -> Unit) {
    var webui by rememberSaveable { mutableStateOf(initial.webuiUrl) }
    var relay by rememberSaveable { mutableStateOf(initial.relayUrl) }
    var password by rememberSaveable { mutableStateOf(initial.password) }
    var token by rememberSaveable { mutableStateOf(initial.budgetToken) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val form = ConnectionForm(webui, relay, password, token)
    val errors = if (tried) form.errors() else emptySet()

    Column(
        Modifier.fillMaxSize().statusBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.setup_title), style = BudgetType.PageTitle)
        Text(stringResource(R.string.setup_intro), style = BudgetType.Secondary)
        Field(webui, { webui = it }, R.string.setup_webui, ConnectionForm.Field.WebUi in errors,
            R.string.setup_error_https, KeyboardType.Uri)
        Field(password, { password = it }, R.string.setup_password, ConnectionForm.Field.Password in errors,
            R.string.setup_error_password, KeyboardType.Password, secret = true)
        Field(relay, { relay = it }, R.string.setup_relay, ConnectionForm.Field.Relay in errors,
            R.string.setup_error_https, KeyboardType.Uri)
        Field(token, { token = it }, R.string.setup_token, false, null, KeyboardType.Password, secret = true,
            hint = R.string.setup_token_hint)
        failure?.let { Text(it, style = BudgetType.Secondary.copy(color = androidx.compose.ui.graphics.Color(0xFFB3321F))) }
        Button(
            onClick = {
                tried = true
                form.validate().onSuccess(onSave)
            },
            enabled = !saving,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(stringResource(if (saving) R.string.setup_connecting else R.string.setup_save)) }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    isError: Boolean,
    error: Int?,
    keyboard: KeyboardType,
    secret: Boolean = false,
    hint: Int? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        isError = isError,
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        supportingText = when {
            isError && error != null -> ({ Text(stringResource(error)) })
            hint != null -> ({ Text(stringResource(hint)) })
            else -> null
        },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}
