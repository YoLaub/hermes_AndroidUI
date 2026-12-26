package store.johnworld.famille.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import store.johnworld.famille.DIFFICULTIES
import store.johnworld.famille.Dish
import store.johnworld.famille.GastonState
import store.johnworld.famille.RECIPE_CATEGORIES
import store.johnworld.famille.RecipeForm
import store.johnworld.famille.amount
import store.johnworld.famille.count
import store.johnworld.famille.deleteRecipe
import store.johnworld.famille.discardDraft
import store.johnworld.famille.draftFrom
import store.johnworld.famille.dropChanges
import store.johnworld.famille.durationText
import store.johnworld.famille.edit
import store.johnworld.famille.editRecipe
import store.johnworld.famille.keepEditing
import store.johnworld.famille.relay.Ingredient
import store.johnworld.famille.relay.Recipe
import store.johnworld.famille.resumeDraft
import store.johnworld.famille.saveRecipe
import store.johnworld.famille.scaled
import store.johnworld.famille.stopEditing
import store.johnworld.famille.writeRecipe

private fun String.titled() = replaceFirstChar(Char::uppercase)

@Composable
fun Book(state: GastonState, act: Act, onRetry: () -> Unit, onOpen: (String) -> Unit) {
    if (state.meals.book?.isEmpty() == true && state.meals.draft == null) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            if (state.offline) OfflineBanner(state, onRetry)
            EmptyPage(Icons.AutoMirrored.Outlined.MenuBook, "Votre carnet est vide",
                "Ajoutez une première recette : écrivez-la vous-même, ou collez-la, et Gaston la met en forme.") {
                GastonButton("Ajouter une recette", { onOpen(NEW_RECIPE_PAGE) }, Modifier.fillMaxWidth(), icon = Icons.Outlined.Add)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            RecipeList(state, onPick = { onOpen(bookPage(it)) }) {
                if (state.offline) OfflineBanner(state, onRetry)
                state.meals.draft?.let { draft ->
                    ProposalFrame {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Brouillon : ${draft.name.trim().ifEmpty { "sans titre" }}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text("Pas encore dans le carnet", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                            }
                            GastonButton("Reprendre", { act { resumeDraft() } }, tone = Tone.Quiet)
                        }
                    }
                }
            }
        }
        if (state.meals.draft == null) GastonButton("Ajouter une recette", { onOpen(NEW_RECIPE_PAGE) },
            Modifier.fillMaxWidth().padding(20.dp, 12.dp), icon = Icons.Outlined.Add)
    }
}

/** The book, filtered by category. The same list serves to choose a recipe for a meal. */
@Composable
fun RecipeList(state: GastonState, onPick: (Recipe) -> Unit, top: @Composable () -> Unit = {}) {
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val book = state.meals.book
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        item { top() }
        if (book == null) {
            item {
                if (!state.offline) LinearProgressIndicator(Modifier.fillMaxWidth())
                else EmptyPage(Icons.AutoMirrored.Outlined.MenuBook, "Carnet pas encore lu", "Vos recettes s’afficheront au retour du réseau.")
            }
            return@LazyColumn
        }
        val used = RECIPE_CATEGORIES.filter { category -> book.any { category in it.categories } }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
                Choice("Tout", filter == null) { filter = null }
                for (category in used) Choice(category.titled(), filter == category) { filter = category }
            }
        }
        val shown = book.filter { filter == null || filter in it.categories }.sortedBy { it.name.lowercase() }
        items(shown, key = { it.recipeId }) { recipe ->
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(recipe) }.heightIn(min = 72.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                val drawing = state.drawings[recipe.drawingId].orEmpty()
                Box(Modifier.size(52.dp).inset(RoundedCornerShape(16.dp)), Alignment.Center) {
                    if (drawing.isNotEmpty()) DishPicture(drawing, Modifier.size(44.dp))
                    else Icon(Icons.Outlined.Restaurant, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text(recipe.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(listOf(recipe.categories.joinToString(", ").titled(), durationText(recipe.planning.durationTotal), count(recipe.portions, "portion")).joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                }
            }
            HorizontalDivider()
        }
    }
}

/** A dish to read. [mine] is the book's own entry, which can be changed or removed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipeScreen(dish: Dish, state: GastonState, act: Act, onBack: () -> Unit, mine: Recipe?, onCook: ((Int) -> Unit)?) {
    val sheet = dish.sheet
    var portions by rememberSaveable(dish.name) { mutableIntStateOf(sheet?.portions ?: 4) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize()) { Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(pagePadding)) {
        BackTitle("Recette", onBack) {
            if (mine != null) {
                val free = !state.offline && !state.meals.sending
                IconButton({ act { editRecipe(mine) } }, enabled = free) { Icon(Icons.Outlined.Edit, "Modifier") }
                IconButton({ onBack(); act { deleteRecipe(mine) } }, enabled = free) { Icon(Icons.Outlined.DeleteOutline, "Supprimer du carnet") }
            }
        }
        Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Text(dish.name, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            state.drawings[dish.drawingId]?.takeIf { it.isNotEmpty() }?.let { DishPicture(it, Modifier.size(96.dp)) }
        }
        if (sheet == null) {
            Text("Gaston n’a pas gardé la recette de ce plat.", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        val facts = listOf(durationText(sheet.durationTotal), sheet.difficulty.titled(), dish.categories.joinToString(", ").titled()).filter(String::isNotEmpty)
        if (facts.isNotEmpty()) Fact(Icons.Outlined.Schedule, facts.joinToString(" · "))
        Stepper(portions, Modifier.padding(top = 16.dp)) { portions = it }
        SectionLabel("Ingrédients")
        Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp))) {
            sheet.ingredients.forEachIndexed { index, line ->
                if (index > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(line.name.titled(), style = MaterialTheme.typography.bodyMedium)
                        if (line.note.isNotEmpty()) Text(line.note, color = quiet, style = MaterialTheme.typography.labelLarge)
                    }
                    Text(line.amount(sheet.portions, portions), color = quiet, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (portions != sheet.portions && sheet.ingredients.any { it.quantity.isNotBlank() && scaled(it.quantity, 1, 1000) == it.quantity.trim() }) {
            Text("Les quantités sans chiffre simple restent celles de ${count(sheet.portions, "portion")}.", Modifier.padding(top = 8.dp), color = quiet, style = MaterialTheme.typography.bodyMedium)
        }
        if (sheet.equipment.isNotEmpty()) {
            SectionLabel("Ustensiles")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (tool in sheet.equipment) Text(tool.titled(), Modifier.inset(RoundedCornerShape(18.dp)).padding(14.dp, 7.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (sheet.preparation.isNotEmpty()) {
            SectionLabel("Préparation")
            sheet.preparation.forEachIndexed { index, step ->
                Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
                    Text("${index + 1}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text(step, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if (sheet.attentionPoints.isNotBlank()) Row(Modifier.padding(top = 16.dp).fillMaxWidth().inset(RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Info, null)
            Column {
                Text("À savoir", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(sheet.attentionPoints, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (onCook != null) GastonButton("Cuisiner", { onCook(portions) }, Modifier.fillMaxWidth().padding(20.dp, 12.dp), icon = Icons.Outlined.PlayArrow) }
}

@Composable
private fun Stepper(portions: Int, modifier: Modifier = Modifier, onChange: (Int) -> Unit) =
    Row(modifier.inset(RoundedCornerShape(28.dp)).padding(2.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        RoundButton(Icons.Outlined.Remove, "Moins de portions") { onChange((portions - 1).coerceAtLeast(1)) }
        Text(count(portions, "portion"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        RoundButton(Icons.Outlined.Add, "Plus de portions") { onChange((portions + 1).coerceAtMost(20)) }
    }

/** Paste or write freely and let Gaston sort it, or fill the page oneself. */
@Composable
fun NewRecipeScreen(state: GastonState, act: Act, onBack: () -> Unit) {
    var words by rememberSaveable { mutableStateOf("") }
    val reading = state.meals.reading
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding), Arrangement.spacedBy(16.dp)) {
        BackTitle("Nouvelle recette", onBack, Icons.Outlined.Close)
        Text("Écrivez ou collez votre recette comme elle vient. Gaston la met en forme, vous relisez avant d’enregistrer.", style = MaterialTheme.typography.bodyLarge)
        Field(words, { words = it }, "Votre recette", Modifier.fillMaxWidth(), hint = "Gratin de courgettes pour 4 : 800 g de courgettes…", lines = 8, max = 6000)
        if (reading) {
            Text("Gaston lit votre recette…", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            GastonButton("Gaston, mets-la en forme", { act { if (draftFrom(words)) onBack() } }, Modifier.fillMaxWidth(), enabled = words.isNotBlank() && !state.offline)
            GastonButton("Remplir la fiche moi-même", { onBack(); act { writeRecipe() } }, Modifier.fillMaxWidth(), Tone.Quiet)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipeEditor(form: RecipeForm, state: GastonState, act: Act) {
    /** Touching a field makes it the parent's own: it is no longer an estimate. */
    fun change(field: String? = null, edited: RecipeForm) = act { edit(edited.copy(estimated = edited.estimated - setOfNotNull(field))) }
    val estimate: @Composable (String) -> (@Composable () -> Unit)? = { field -> if (field in form.estimated) ({ Estimated() }) else null }
    val wide = Modifier.fillMaxWidth()
    if (state.meals.leaving) AlertDialog(
        onDismissRequest = { act { keepEditing() } },
        confirmButton = { GastonButton("Continuer", { act { keepEditing() } }) },
        dismissButton = { GastonButton("Abandonner", { act { dropChanges() } }, tone = Tone.Quiet) },
        title = { Text("Quitter sans enregistrer ?") },
        text = { Text("Vos changements sur cette recette seront perdus.") },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    )
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(20.dp, 8.dp)) {
            BackTitle(if (form.isNew) "Nouvelle recette" else "Modifier la recette", { act { stopEditing() } }, Icons.Outlined.Close)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(pagePadding), Arrangement.spacedBy(8.dp)) {
            if (form.estimated.isNotEmpty()) ProposalFrame(Modifier.padding(top = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GastonMark(24.dp)
                    Text("Voici ce que Gaston a compris. Les champs « Estimé » viennent de lui : vérifiez-les. Rien n’est enregistré pour l’instant.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            SectionLabel("Titre")
            Field(form.name, { change(edited = form.copy(name = it)) }, "Titre", wide, max = 120)
            Label("Catégories", "categories" in form.estimated)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (category in RECIPE_CATEGORIES) Choice(category.titled(), category in form.categories) {
                    change("categories", form.copy(categories = if (category in form.categories) form.categories - category else form.categories + category))
                }
            }
            Label("Portions", "portions" in form.estimated)
            Stepper(form.portions) { change("portions", form.copy(portions = it)) }
            SectionLabel("Durée totale")
            Field(form.durationTotal, { change("duration_total", form.copy(durationTotal = it)) }, "Durée totale", wide, "55 min", max = 80, mark = estimate("duration_total"))
            SectionLabel("Préparation")
            Field(form.preparationActive, { change("preparation_active", form.copy(preparationActive = it)) }, "Temps de préparation", wide, "15 min", max = 80, mark = estimate("preparation_active"))
            SectionLabel("Cuisson ou repos")
            Field(form.cookingOrWaiting, { change("cooking_or_waiting", form.copy(cookingOrWaiting = it)) }, "Temps de cuisson ou de repos", wide, "40 min", max = 80, mark = estimate("cooking_or_waiting"))
            Label("Difficulté", "difficulty" in form.estimated)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (level in DIFFICULTIES) Choice(level.titled(), form.difficulty.trim().lowercase() == level) { change("difficulty", form.copy(difficulty = level)) }
            }
            SectionLabel("Ustensiles, séparés par des virgules")
            Field(form.equipment, { change("essential_equipment", form.copy(equipment = it)) }, "Ustensiles", wide, "Saladier, plat à gratin", mark = estimate("essential_equipment"))
            SectionLabel("Ingrédients")
            form.ingredients.forEachIndexed { index, line ->
                fun put(changed: Ingredient) = change(edited = form.copy(ingredients = form.ingredients.toMutableList().also { it[index] = changed }))
                Column(wide.raised(RoundedCornerShape(24.dp)).padding(12.dp), Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Field(line.name, { put(line.copy(name = it)) }, "Ingrédient ${index + 1}", Modifier.weight(1f), "Ingrédient", max = 200)
                        IconButton({ change(edited = form.copy(ingredients = form.ingredients.filterIndexed { i, _ -> i != index }.ifEmpty { listOf(Ingredient("")) })) }) {
                            Icon(Icons.Outlined.Close, "Retirer ${line.name.ifEmpty { "cette ligne" }}")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(line.quantity, { put(line.copy(quantity = it)) }, "Quantité de ${line.name}", Modifier.weight(1f), "Quantité", max = 80)
                        Field(line.unit, { put(line.copy(unit = it)) }, "Unité de ${line.name}", Modifier.weight(1f), "Unité", max = 40)
                    }
                }
            }
            if (form.ingredients.size < 100) GastonButton("Ajouter un ingrédient", { change(edited = form.copy(ingredients = form.ingredients + Ingredient(""))) }, tone = Tone.Quiet, icon = Icons.Outlined.Add)
            SectionLabel("Étapes")
            form.steps.forEachIndexed { index, step ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(step, { text -> change(edited = form.copy(steps = form.steps.toMutableList().also { it[index] = text })) }, "Étape ${index + 1}", Modifier.weight(1f), lines = 2)
                    IconButton({ change(edited = form.copy(steps = form.steps.filterIndexed { i, _ -> i != index }.ifEmpty { listOf("") })) }) {
                        Icon(Icons.Outlined.Close, "Retirer l’étape ${index + 1}")
                    }
                }
            }
            if (form.steps.size < 30) GastonButton("Ajouter une étape", { change(edited = form.copy(steps = form.steps + "")) }, tone = Tone.Quiet, icon = Icons.Outlined.Add)
            SectionLabel("À savoir (facultatif)")
            Field(form.attentionPoints, { change(edited = form.copy(attentionPoints = it)) }, "À savoir", wide, lines = 2)
        }
        val missing = form.missing()
        Column(Modifier.padding(20.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
            if (state.offline) Text("Enregistrer demande une connexion. " +
                if (form.isNew) "Votre brouillon reste sur ce téléphone." else "Gardez cette page ouverte : vos changements ne sont pas encore enregistrés.",
                style = MaterialTheme.typography.bodyMedium)
            else if (missing.isNotEmpty()) Text("Il manque ${missing.joinToString(", ")}.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Row(wide, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (form.isNew) GastonButton("Écarter", { act { discardDraft() } }, tone = Tone.Quiet)
                GastonButton("Enregistrer", { act { saveRecipe() } }, Modifier.weight(1f), icon = Icons.Outlined.Check,
                    enabled = missing.isEmpty() && !state.offline && !state.meals.sending)
            }
        }
    }
}

@Composable
private fun Label(text: String, estimated: Boolean) = Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    SectionLabel(text)
    if (estimated) Box(Modifier.padding(bottom = 6.dp)) { Estimated() }
}

@Composable
private fun Estimated() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Icon(Icons.Outlined.Info, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
    Text("Estimé", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
}
