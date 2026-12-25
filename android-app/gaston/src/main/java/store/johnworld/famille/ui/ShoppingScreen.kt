package store.johnworld.famille.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import store.johnworld.famille.GastonState
import store.johnworld.famille.articles
import store.johnworld.famille.askForList
import store.johnworld.famille.count
import store.johnworld.famille.productNamed
import store.johnworld.famille.proposedLists
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.relay.ShoppingItem
import store.johnworld.famille.suggestionsFor

/** The order one walks a shop in; the relay names the aisle of each item. */
private val aisles = listOf("Fruits et légumes", "Crèmerie", "Boulangerie", "Viandes et poissons", "Épicerie", "Boissons",
    "Surgelés", "Hygiène et maison", "Autres")

@Composable
fun ShoppingScreen(
    state: GastonState, onSettings: () -> Unit, onRetry: () -> Unit, onAdd: (String, String?, () -> Unit) -> Unit,
    onCheck: (ShoppingItem, Boolean) -> Unit, onClose: () -> Unit, act: Act, ways: OtherWays,
) {
    var view by rememberSaveable { mutableIntStateOf(0) }
    var typed by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }
    val field: @Composable (String, () -> Unit) -> Unit = { label, onDone ->
        ArticleField(typed, { typed = it }, label, onTrouble = { act { say(it) } }, onMore = { more = true }, onDone = onDone)
    }
    if (more) OtherWaysSheet(state.offline, onDismiss = { more = false },
        onBarcode = { more = false; ways.barcode { code -> act { productNamed(code)?.let { typed = it } } } },
        onPhoto = { more = false; ways.photo() }, onFile = { more = false; ways.file() },
        onList = { more = false; view = 0; act { askForList() } })
    val items = state.list?.items.orEmpty()
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) {
            PageTitle("Courses", onSettings)
            Segments(listOf("À acheter", "À la maison"), view) { view = it }
        }
        if (view == 1) {
            HomeStock(state, act, onRetry, typed, { typed = it }, field, ways.photo)
            return@Column
        }
        LazyColumn(Modifier.weight(1f), contentPadding = pagePadding) {
            if (state.offline) item { OfflineBanner(state, onRetry) }
            item { AddField(state, typed, { typed = it }, field, onAdd) }
            if (state.waiting.isNotEmpty()) item { WaitingCard(state.waiting, act) }
            if (state.offline) item { OfflineHelp() }
            if (state.listAsked) item {
                Row(Modifier.padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    GastonMark(32.dp, mood = Mood.Thinking)
                    Text("Gaston prépare une liste. Cela peut prendre une minute.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(proposedLists(state), key = { it.proposalId }) { ProposedList(it, state, act) }
            when {
                state.today == null -> if (!state.offline) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 24.dp)) }
                items.isEmpty() -> item { EmptyPage(Icons.Outlined.ShoppingBasket, "Votre liste est vide", "Écrivez un article dans le champ du haut.") }
                items.all { it.checked } -> item {
                    Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        Text("Tout est dans le panier", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
            val groups = items.groupBy { it.aisle }.toList().sortedBy { (aisle, _) -> aisles.indexOf(aisle).let { if (it < 0) aisles.size else it } }
            items(groups, key = { it.first }) { (aisle, inAisle) ->
                SectionLabel(aisle)
                Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp))) {
                    inAisle.forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider()
                        ItemRow(item) { onCheck(item, it) }
                    }
                }
            }
        }
        if (items.any { it.checked }) Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
            if (state.offline) Text("Clôturer demande une connexion.", style = MaterialTheme.typography.bodyMedium)
            GastonButton("Clôturer la liste", onClose, Modifier.fillMaxWidth(), icon = Icons.Outlined.CheckCircle,
                enabled = !state.closing && !state.offline)
        }
    }
}

@Composable
private fun AddField(state: GastonState, typed: String, onType: (String) -> Unit, field: @Composable (String, () -> Unit) -> Unit, onAdd: (String, String?, () -> Unit) -> Unit) {
    val now by rememberUpdatedState(typed)
    fun add(label: String, quantity: String?) {
        if (label.isBlank()) return
        val sent = typed
        onAdd(label, quantity) { if (now == sent) onType("") } // what is typed meanwhile is kept
    }
    field("Ajouter un article") { add(typed, null) }
    val offered = suggestionsFor(typed, state.suggestions)
    if (typed.isNotBlank()) Column(Modifier.fillMaxWidth().padding(top = 8.dp).raised(RoundedCornerShape(24.dp))) {
        for (known in offered) OfferRow(known.label, known.quantityText) { add(known.label, known.quantityText) }
        if (offered.none { it.label.equals(typed.trim(), ignoreCase = true) }) OfferRow("Ajouter « ${typed.trim()} »", null) { add(typed, null) }
    }
}

@Composable
fun ArticleField(typed: String, onChange: (String) -> Unit, label: String, onTrouble: (String) -> Unit, onMore: () -> Unit, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val voice = rememberVoiceField(onChange, onTrouble)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { BasicTextField(
        typed, { onChange(it.take(160)) }, Modifier.weight(1f).semantics { contentDescription = label },
        singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        decorationBox = { field ->
            Row(Modifier.heightIn(min = 56.dp).inset(RoundedCornerShape(28.dp)).padding(start = 18.dp, end = 4.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Icons.Outlined.Add, null, tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f)) {
                    if (typed.isEmpty()) Text(if (voice.listening) "Je vous écoute…" else label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    field()
                }
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { voice.toggle(typed) }, Alignment.Center) {
                    if (voice.listening) Icon(Icons.Outlined.Stop, "Terminer la dictée", tint = colors.primary)
                    else Icon(Icons.Outlined.Mic, "Dicter un article")
                }
            }
        },
    )
    RoundButton(Icons.Outlined.MoreVert, "Ajouter autrement", onMore) }
}

@Composable
fun OfferRow(text: String, quantity: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    if (quantity != null) Text(quantity, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun ItemRow(item: ShoppingItem, onCheck: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().toggleable(item.checked, role = Role.Checkbox, onValueChange = onCheck).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Text(item.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = if (item.checked) colors.onSurfaceVariant else colors.onSurface,
            textDecoration = if (item.checked) TextDecoration.LineThrough else null)
        item.quantityText?.let { Text(it, Modifier.inset(RoundedCornerShape(12.dp)).padding(10.dp, 3.dp), style = MaterialTheme.typography.labelLarge) }
        CheckMark(item.checked)
    }
}

@Composable
fun CheckMark(on: Boolean) {
    val colors = MaterialTheme.colorScheme
    val box = RoundedCornerShape(9.dp)
    Box(Modifier.size(28.dp).then(if (on) Modifier.background(colors.primary, box) else Modifier.border(2.dp, colors.outline, box)), Alignment.Center) {
        if (on) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = colors.onPrimary)
    }
}

/** A list Gaston suggests, apart from the parents' own until one of them agrees. */
@Composable
private fun ProposedList(proposal: Proposal, state: GastonState, act: Act) = ProposalFrame(Modifier.padding(top = 12.dp)) {
    val lines = articles(proposal)
    ProposalHeader()
    Text("Il vous manque ${count(lines.size, "article")} :", style = MaterialTheme.typography.bodyMedium)
    Column {
        lines.forEachIndexed { index, (label, quantity) ->
            if (index > 0) HorizontalDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (quantity != null) Text(quantity, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    val free = state.deciding == null && !state.offline
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp, Alignment.End)) {
        GastonButton("Écarter", { act { reject(proposal) } }, tone = Tone.Quiet, enabled = free)
        GastonButton("Valider", { act { confirm(proposal) } }, tone = Tone.Soft, icon = Icons.Outlined.Check, enabled = free)
    }
}
