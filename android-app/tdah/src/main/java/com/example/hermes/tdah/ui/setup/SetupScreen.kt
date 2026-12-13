package com.example.hermes.tdah.ui.setup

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.hermes.tdah.data.Connection
import com.example.hermes.tdah.data.ConnectionForm
import com.example.hermes.tdah.ui.theme.TdahType

/** First launch (and later edits): where the WebUI and the relay are, the WebUI password, the TDAH token. */
@Composable
fun SetupScreen(initial: ConnectionForm, saving: Boolean, failure: String?, onSave: (Connection) -> Unit) {
    var webui by rememberSaveable { mutableStateOf(initial.webuiUrl) }
    var relay by rememberSaveable { mutableStateOf(initial.relayUrl) }
    var password by rememberSaveable { mutableStateOf(initial.password) }
    var token by rememberSaveable { mutableStateOf(initial.tdahToken) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val form = ConnectionForm(webui, relay, password, token)
    val errors = if (tried) form.errors() else emptySet()

    Column(
        Modifier.fillMaxSize().statusBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Connexion", style = TdahType.PageTitle)
        Text("Le chat avec l’agent passe par la WebUI Hermes ; tes actions et tes dépôts viennent du relais.", style = TdahType.Secondary)
        Field(webui, { webui = it }, "Adresse de la WebUI", ConnectionForm.Field.WebUi in errors,
            "Adresse https:// attendue", KeyboardType.Uri)
        Field(password, { password = it }, "Mot de passe de la WebUI", ConnectionForm.Field.Password in errors,
            "Mot de passe requis", KeyboardType.Password, secret = true)
        Field(relay, { relay = it }, "Adresse du relais", ConnectionForm.Field.Relay in errors,
            "Adresse https:// attendue", KeyboardType.Uri)
        Field(token, { token = it }, "Jeton TDAH", false, null, KeyboardType.Password, secret = true,
            hint = "Facultatif pour le chat ; nécessaire pour Maintenant et Vue d’ensemble.")
        failure?.let { Text(it, style = TdahType.Secondary.copy(color = com.example.hermes.tdah.ui.theme.TdahColors.Coral)) }
        Button(
            onClick = {
                tried = true
                form.validate().onSuccess(onSave)
            },
            enabled = !saving,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (saving) "Connexion…" else "Se connecter") }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    isError: Boolean,
    error: String?,
    keyboard: KeyboardType,
    secret: Boolean = false,
    hint: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        isError = isError,
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        supportingText = when {
            isError && error != null -> ({ Text(error) })
            hint != null -> ({ Text(hint) })
            else -> null
        },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}
