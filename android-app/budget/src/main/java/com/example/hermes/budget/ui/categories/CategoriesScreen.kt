package com.example.hermes.budget.ui.categories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.CategoriesState
import com.example.hermes.budget.R
import com.example.hermes.budget.agent.Receipts
import com.example.hermes.budget.categories.CategoryForm
import com.example.hermes.budget.categories.CategoryGroups
import com.example.hermes.budget.categories.Euros
import com.example.hermes.budget.overview.Category
import com.example.hermes.budget.ui.Money
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

private val COLORS = listOf("#0E6B68", "#2F5FA7", "#B8741A", "#7A5AA6", "#5F6B78", "#98A2AD")
private const val NEW = "new"

/** Screen 6 of spec §7: category configuration, the app's only direct write (Mario reads the descriptions). */
@Composable
fun CategoriesScreen(
    state: CategoriesState,
    onBack: () -> Unit,
    onSave: (id: String?, fields: Map<String, Any?>, done: (Boolean) -> Unit) -> Unit,
    onMerge: (sources: List<String>, target: String, done: (Boolean) -> Unit) -> Unit,
    onAnswerMerge: (Boolean) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var merging by rememberSaveable { mutableStateOf(false) }
    var sources by remember { mutableStateOf(setOf<String>()) }
    var target by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.categories_title), style = BudgetType.PageTitle)
        }
        state.message?.let { Text(it, style = BudgetType.Secondary.copy(color = BudgetColors.WarningText),
            modifier = Modifier.fillMaxWidth().background(BudgetColors.WarningBackground, RoundedCornerShape(10.dp)).padding(12.dp)) }
        state.validation?.let { validation ->
            Card {
                Text(stringResource(R.string.categories_merge_validation), style = BudgetType.BodyStrong)
                Text(Receipts.impact(validation.impact), style = BudgetType.Body)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onAnswerMerge(true) }, shape = RoundedCornerShape(10.dp)) { Text(stringResource(R.string.validation_confirm)) }
                    OutlinedButton(onClick = { onAnswerMerge(false) }, shape = RoundedCornerShape(10.dp)) { Text(stringResource(R.string.validation_reject)) }
                }
            }
        }
        if (merging) {
            Text(stringResource(R.string.categories_merge_help), style = BudgetType.Secondary)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { editing = NEW }, shape = RoundedCornerShape(10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(stringResource(R.string.categories_new))
                }
                OutlinedButton(onClick = { merging = true; editing = null; sources = emptySet(); target = null },
                    enabled = state.categories.size >= 2, shape = RoundedCornerShape(10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(stringResource(R.string.categories_merge))
                }
            }
        }
        if (editing == NEW) {
            CategoryEditor(null, state.busy, state.categories, onCancel = { editing = null }) { fields -> onSave(null, fields) { ok -> if (ok) editing = null } }
        }
        if (state.loading && state.categories.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator(color = BudgetColors.Accent) }
        }
        if (!state.loading && state.categories.isEmpty() && editing != NEW) {
            Text(stringResource(R.string.categories_empty), style = BudgetType.Secondary)
        }
        CategoryGroups.ordered(state.categories).forEach { category ->
            val inGroup = category.parentId != null && state.categories.any { it.id == category.parentId }
            when {
                merging -> MergeRow(category, category.id in sources, category.id == target,
                    onSource = { sources = if (category.id in sources) sources - category.id else sources + category.id
                        if (target == category.id) target = null },
                    onTarget = { target = category.id; sources = sources - category.id })
                editing == category.id -> CategoryEditor(category, state.busy, state.categories, onCancel = { editing = null }) { fields ->
                    onSave(category.id, fields) { ok -> if (ok) editing = null }
                }
                else -> Row(Modifier.fillMaxWidth().padding(start = if (inGroup) 24.dp else 0.dp).background(BudgetColors.Surface, RoundedCornerShape(12.dp))
                    .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)).clickable { editing = category.id; merging = false }
                    .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Swatch(category.color)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(category.name, style = BudgetType.BodyStrong.copy(color = if (category.archived) BudgetColors.TextSecondary else BudgetColors.Text))
                        if (category.description.isNotBlank()) Text(category.description, style = BudgetType.Small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(when {
                        category.archived -> stringResource(R.string.categories_archived)
                        category.monthlyBudget != null -> stringResource(R.string.categories_budget_per_month, Money.formatWhole(category.monthlyBudget).removePrefix("+"))
                        else -> ""
                    }, style = BudgetType.Small)
                }
            }
        }
        if (merging) {
            val targetName = state.categories.firstOrNull { it.id == target }?.name
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { target?.let { t -> onMerge(sources.toList(), t) { ok -> if (ok) merging = false } } },
                    enabled = sources.isNotEmpty() && target != null && !state.busy, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(if (targetName != null) stringResource(R.string.categories_merge_into, sources.size, targetName)
                    else stringResource(R.string.categories_merge))
                }
                OutlinedButton(onClick = { merging = false }, shape = RoundedCornerShape(10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun MergeRow(category: Category, isSource: Boolean, isTarget: Boolean, onSource: () -> Unit, onTarget: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(BudgetColors.Surface, RoundedCornerShape(12.dp))
        .border(1.dp, if (isTarget) BudgetColors.Accent else BudgetColors.Rule, RoundedCornerShape(12.dp))
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = isSource, onCheckedChange = { onSource() })
        Swatch(category.color)
        Text(category.name, style = BudgetType.Body, modifier = Modifier.weight(1f).padding(start = 10.dp))
        Text(stringResource(R.string.categories_target), style = BudgetType.Small)
        RadioButton(selected = isTarget, onClick = onTarget)
    }
}

@Composable
internal fun CategoryEditor(
    category: Category?,
    busy: Boolean,
    all: List<Category>,
    onCancel: () -> Unit,
    onSave: (Map<String, Any?>) -> Unit,
) {
    var name by rememberSaveable(category?.id) { mutableStateOf(category?.name.orEmpty()) }
    var budget by rememberSaveable(category?.id) { mutableStateOf(Euros.edit(category?.monthlyBudget)) }
    var description by rememberSaveable(category?.id) { mutableStateOf(category?.description.orEmpty()) }
    var color by rememberSaveable(category?.id) { mutableStateOf(category?.color ?: COLORS.first()) }
    var archived by rememberSaveable(category?.id) { mutableStateOf(category?.archived ?: false) }
    var parent by rememberSaveable(category?.id) { mutableStateOf(category?.parentId) }
    var tried by rememberSaveable(category?.id) { mutableStateOf(false) }
    val form = CategoryForm(name, color, description, budget, parent)
    val errors = if (tried) form.errors() else emptySet()
    Card {
        Text(stringResource(if (category == null) R.string.categories_new else R.string.categories_edit), style = BudgetType.BodyStrong)
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.categories_name)) },
            isError = CategoryForm.Field.Name in errors, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
        OutlinedTextField(budget, { budget = it }, label = { Text(stringResource(R.string.categories_budget)) },
            isError = CategoryForm.Field.Budget in errors, singleLine = true, suffix = { Text("€") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = { Text(stringResource(if (CategoryForm.Field.Budget in errors) R.string.categories_budget_error else R.string.categories_budget_hint)) },
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
        OutlinedTextField(description, { description = it }, label = { Text(stringResource(R.string.categories_description)) },
            supportingText = { Text(stringResource(R.string.categories_description_hint)) }, minLines = 2, maxLines = 5,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            COLORS.forEach { hex ->
                Box(Modifier.size(36.dp).background(parse(hex), CircleShape).clickable { color = hex }, Alignment.Center) {
                    if (hex == color) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
        val groups = CategoryGroups.groupChoices(all, category)
        if (groups.isNotEmpty()) GroupPicker(groups, parent) { parent = it }
        if (category != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.categories_archive), style = BudgetType.Body, modifier = Modifier.weight(1f))
                Switch(archived, { archived = it })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                tried = true
                if (form.errors().isEmpty()) onSave(form.payload() + if (category != null) mapOf("archived" to archived) else emptyMap())
            }, enabled = !busy, shape = RoundedCornerShape(10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                Text(stringResource(R.string.categories_save))
            }
            OutlinedButton(onClick = onCancel, shape = RoundedCornerShape(10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

/** "Groupe": none (top level) or one of [groups]. */
@Composable
private fun GroupPicker(groups: List<Category>, selected: String?, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val none = stringResource(R.string.categories_group_none)
    Box {
        OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.categories_group, groups.firstOrNull { it.id == selected }?.name ?: none),
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(none) }, onClick = { onPick(null); open = false })
            groups.forEach { group ->
                DropdownMenuItem(text = { Text(group.name) }, leadingIcon = { Swatch(group.color) },
                    onClick = { onPick(group.id); open = false })
            }
        }
    }
}

@Composable
internal fun Swatch(hex: String) = Box(Modifier.size(12.dp).background(parse(hex), CircleShape))

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(BudgetColors.Surface, RoundedCornerShape(12.dp))
        .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

private fun parse(hex: String): Color = Color(android.graphics.Color.parseColor(hex))
