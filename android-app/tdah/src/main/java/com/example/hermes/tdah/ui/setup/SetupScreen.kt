package com.example.hermes.tdah.ui.setup

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.hermes.tdah.notice.ReminderAlarm
import com.example.hermes.tdah.remind.ReminderChoice
import com.example.hermes.tdah.remind.ReminderHours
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
fun SetupScreen(initial: ConnectionForm, saving: Boolean, failure: String?, onSave: (Connection) -> Unit,
                reminders: ReminderChoice, onReminders: (ReminderChoice) -> Unit) {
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
        Reminders(reminders, onReminders)
    }
}

/** Spec §8.1: the « Rappels » switch (on by default) and the quiet hours, saved as soon as they change. */
@Composable
private fun Reminders(choice: ReminderChoice, onChange: (ReminderChoice) -> Unit) {
    val context = LocalContext.current
    var exact by remember { mutableStateOf(ReminderAlarm.canBeExact(context)) }
    // Back from Android's « Alarmes et rappels » screen: read the permission again.
    LifecycleResumeEffect(Unit) {
        exact = ReminderAlarm.canBeExact(context)
        onPauseOrDispose { }
    }
    Spacer(Modifier.height(10.dp))
    Text("Rappels", style = TdahType.PageTitle)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Rappels", style = TdahType.Body, modifier = Modifier.weight(1f))
        Switch(checked = choice.enabled, onCheckedChange = { onChange(choice.copy(enabled = it)) })
    }
    if (!choice.enabled) return
    Text("Pas de rappel de ${ReminderHours.label(choice.quietStart)} à ${ReminderHours.label(choice.quietEnd)}.",
        style = TdahType.Secondary)
    HourRow("Début", choice.quietStart) { onChange(choice.copy(quietStart = it)) }
    HourRow("Fin", choice.quietEnd) { onChange(choice.copy(quietEnd = it)) }
    if (!exact && Build.VERSION.SDK_INT >= 31) {
        Text("Pour qu’un rappel arrive à l’heure exacte, autorise « Alarmes et rappels ».", style = TdahType.Secondary)
        TextButton(onClick = {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:${context.packageName}")))
            }
        }) { Text("Autoriser") }
    }
}

@Composable
private fun HourRow(label: String, hour: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TdahType.Body, modifier = Modifier.weight(1f))
        IconButton(onClick = { onChange(ReminderHours.step(hour, -1)) }) {
            Icon(Icons.Outlined.Remove, "$label : une heure plus tôt")
        }
        Text(ReminderHours.label(hour), style = TdahType.BodyStrong)
        IconButton(onClick = { onChange(ReminderHours.step(hour, +1)) }) {
            Icon(Icons.Outlined.Add, "$label : une heure plus tard")
        }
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
