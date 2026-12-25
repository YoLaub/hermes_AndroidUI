package store.johnworld.famille.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Kitchen
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import store.johnworld.famille.GastonState
import store.johnworld.famille.PLACES
import store.johnworld.famille.STATUSES
import store.johnworld.famille.StockForm
import store.johnworld.famille.byPlace
import store.johnworld.famille.count
import store.johnworld.famille.keptOnce
import store.johnworld.famille.placeName
import store.johnworld.famille.relay.StockItem
import store.johnworld.famille.removeStock
import store.johnworld.famille.runningOut
import store.johnworld.famille.saveStock
import store.johnworld.famille.setStatus
import store.johnworld.famille.statusText
import store.johnworld.famille.stockMatching

/** What is at home, place by place. The field finds an item as well as it adds one. */
@Composable
fun HomeStock(
    state: GastonState, act: Act, onRetry: () -> Unit, typed: String, onType: (String) -> Unit,
    field: @Composable (String, () -> Unit) -> Unit, onPhoto: () -> Unit,
) {
    var opened by remember { mutableStateOf<StockItem?>(null) }
    var form by remember { mutableStateOf<StockForm?>(null) }
    val stock = state.stock
    // Otherwise the field takes the keyboard back when a sheet closes, over the item just changed.
    val focus = LocalFocusManager.current
    LaunchedEffect(opened != null || form != null) { if (opened != null || form != null) focus.clearFocus() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        if (state.offline) item { OfflineBanner(state, onRetry) }
        item {
            val new = { if (typed.isNotBlank() && !state.offline) form = StockForm(name = typed.trim()) }
            field("Trouver ou ajouter", new)
            if (typed.isNotBlank()) Column(Modifier.fillMaxWidth().padding(top = 8.dp).raised(RoundedCornerShape(24.dp))) {
                for (item in stockMatching(typed, stock.orEmpty())) OfferRow(item.name, placeName(item.location)) { opened = item }
                if (state.offline) Text("Ajouter demande une connexion.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                else OfferRow("Ajouter « ${typed.trim()} »", null, new)
            }
        }
        if (state.waiting.isNotEmpty()) item { WaitingCard(state.waiting, act) }
        when {
            stock == null -> if (!state.offline) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 24.dp)) }
            stock.isEmpty() -> item {
                EmptyPage(Icons.Outlined.Kitchen, "Rien en stock pour l’instant",
                    "Photographiez un ticket de caisse : Gaston reconnaît les articles, et vous les vérifiez avant qu’ils soient ajoutés.") {
                    GastonButton("Photographier un ticket", onPhoto, Modifier.fillMaxWidth(), icon = Icons.Outlined.PhotoCamera, enabled = !state.offline)
                }
            }
            else -> {
                val short = runningOut(stock)
                if (short > 0) item {
                    Row(Modifier.padding(top = 12.dp).fillMaxWidth().inset(RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Icon(Icons.Outlined.WarningAmber, null)
                        Text("${count(short, "article")} presque ${if (short > 1) "finis ou manquants" else "fini ou manquant"}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                items(byPlace(stock), key = { it.first }) { (place, items) ->
                    SectionLabel(place)
                    Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp))) {
                        items.forEachIndexed { index, item ->
                            if (index > 0) HorizontalDivider()
                            StockRow(item) { opened = item }
                        }
                    }
                }
            }
        }
    }
    opened?.let { item ->
        ItemSheet(item, state.offline, keptOnce(item, stock), onDismiss = { opened = null }, onStatus = { opened = null; onType(""); act { setStatus(item, it) } },
            onEdit = { opened = null; form = StockForm(item) }, onRemove = { opened = null; onType(""); act { removeStock(item) } })
    }
    form?.let { now ->
        // A refusal is said in the sheet: the bar at the bottom of the page is behind it.
        FormSheet(now, state.notice?.takeIf { it.undo == null }?.text, onChange = { form = it }, onDismiss = { form = null }) { act { if (saveStock(now)) { form = null; onType("") } } }
    }
}

@Composable
private fun StockRow(item: StockItem, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 56.dp).padding(16.dp, 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        item.quantityText?.takeIf { it.isNotBlank() }?.let { Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        val icon = when (item.status) { "out" -> Icons.Outlined.ErrorOutline; "low" -> Icons.Outlined.WarningAmber; "use_soon" -> Icons.Outlined.Schedule; else -> null }
        val shape = RoundedCornerShape(16.dp)
        if (icon == null) Text(statusText(item.status), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        else Row((if (item.status == "out") Modifier.background(colors.errorContainer, shape) else Modifier.inset(shape)).padding(10.dp, 5.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            val tint = if (item.status == "out") colors.onErrorContainer else colors.onSurface
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
            Text(statusText(item.status), color = tint, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ItemSheet(item: StockItem, offline: Boolean, listed: Boolean, onDismiss: () -> Unit, onStatus: (String) -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) =
    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(12.dp)) {
            Column {
                Text(item.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text(listOfNotNull(placeName(item.location), item.quantityText?.ifBlank { null }).joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            if (offline) {
                if (listed) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for ((status, text) in STATUSES) if (status == "low" || status == "out") Choice(text, item.status == status) { onStatus(status) }
                }
                Text(if (listed) "Hors ligne, vous pouvez signaler ce qui manque : l’article rejoint vos courses. Le reste demande une connexion."
                    else "Changer cet article demande une connexion.", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((status, text) in STATUSES) Choice(text, item.status == status) { onStatus(status) }
            }
            Text(if (listed) "« Presque fini » et « Manque » l’ajoutent à votre liste de courses."
                else "Gardé à plusieurs endroits : seul celui-ci change, et la liste de courses reste telle quelle.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Column {
                SheetRow("Modifier le nom, la quantité ou l’endroit", onEdit) { Icon(Icons.Outlined.Edit, null) }
                SheetRow("Retirer du stock", onRemove) { Icon(Icons.Outlined.DeleteOutline, null) }
            }
        }
    }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FormSheet(form: StockForm, problem: String?, onChange: (StockForm) -> Unit, onDismiss: () -> Unit, onSave: () -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding(), Arrangement.spacedBy(8.dp)) {
            Text(if (form.item == null) "Ajouter à la maison" else "Modifier", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            SectionLabel("Article")
            Field(form.name, { onChange(form.copy(name = it)) }, "Article", Modifier.fillMaxWidth(), max = 160)
            SectionLabel("Où ?")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (place in PLACES) Choice(placeName(place), form.location == place) { onChange(form.copy(location = place)) }
            }
            SectionLabel("Quantité (facultatif)")
            Field(form.quantity, { onChange(form.copy(quantity = it)) }, "Quantité", Modifier.fillMaxWidth(), "500 g, 2 boîtes…", max = 40)
            if (problem != null) Text(problem, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            GastonButton("Enregistrer", onSave, Modifier.padding(top = 8.dp).fillMaxWidth(), icon = Icons.Outlined.Check, enabled = form.complete)
        }
    }
