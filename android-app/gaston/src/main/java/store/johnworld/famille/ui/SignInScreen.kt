package store.johnworld.famille.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import store.johnworld.famille.Session
import store.johnworld.famille.SignInProblem

private val SignInProblem.words: Pair<String, String>
    get() = when (this) {
        SignInProblem.Refused -> "Jeton refusé." to "Gaston ne reconnaît pas ce jeton. Vérifiez qu’il est complet, puis réessayez."
        SignInProblem.Network -> "Pas de connexion." to "Votre téléphone ne joint pas Gaston. Vérifiez le réseau, puis réessayez."
        SignInProblem.Server -> "Gaston est indisponible." to "Votre jeton n’a pas pu être vérifié. Réessayez dans un moment."
        SignInProblem.NotStored -> "Jeton non enregistré." to "Ce téléphone n’a pas pu le ranger à l’abri. Réessayez."
    }

@Composable
fun SignInScreen(session: Session.SignedOut, onSignIn: (String) -> Unit) {
    // Not saveable on purpose: a token must not reach the system's saved state.
    var token by remember { mutableStateOf("") }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val refused = session.problem == SignInProblem.Refused

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp, 40.dp),
        Arrangement.spacedBy(16.dp)) {
        GastonMark(64.dp)
        Text("Bienvenue chez Gaston", Modifier.semantics { heading() }, color = colors.onSurface, style = MaterialTheme.typography.headlineMedium)
        Text("Collez votre jeton personnel. Vous ne le ferez qu’une fois sur ce téléphone.",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        Text("Jeton personnel", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        BasicTextField(
            token, { token = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Jeton personnel" },
            enabled = !session.checking, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
            decorationBox = { field ->
                Box(Modifier.heightIn(min = 72.dp).inset(shape).then(if (refused) Modifier.border(2.dp, colors.error, shape) else Modifier)
                    .padding(16.dp), Alignment.CenterStart) {
                    if (token.isEmpty()) Text("Collez votre jeton ici", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    field()
                }
            },
        )
        if (session.checking) {
            Text("Gaston vérifie votre jeton…", color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        GastonButton("Coller depuis le presse-papiers", {
            scope.launch {
                clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.let { token = it.toString().trim() }
            }
        }, tone = Tone.Soft, icon = Icons.Outlined.ContentPaste)
        val problem = session.problem
        if (problem == null) {
            Text("Le bouton s’active dès qu’un jeton est collé.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        } else {
            val front = if (refused) colors.onErrorContainer else colors.onSurface
            Row((if (refused) Modifier.background(colors.errorContainer, shape) else Modifier.inset(shape)).fillMaxWidth().padding(16.dp),
                Arrangement.spacedBy(12.dp)) {
                Icon(if (refused) Icons.Outlined.ErrorOutline else Icons.Outlined.CloudOff, null, tint = front)
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(problem.words.first) }
                    append(" ${problem.words.second}")
                }, color = front, style = MaterialTheme.typography.bodyMedium)
            }
        }
        GastonButton(if (problem == null) "Se connecter" else "Réessayer", { onSignIn(token) }, Modifier.fillMaxWidth(),
            icon = if (problem == null) null else Icons.Outlined.Refresh, enabled = token.isNotBlank())
    }
}
