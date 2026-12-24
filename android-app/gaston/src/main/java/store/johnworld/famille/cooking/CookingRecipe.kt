package store.johnworld.famille.cooking

import kotlinx.serialization.Serializable
import store.johnworld.famille.amount
import store.johnworld.famille.plain
import store.johnworld.famille.relay.Ingredient
import store.johnworld.famille.relay.StepDetail
import store.johnworld.famille.relay.TechnicalSheet

/** What the cooking mode needs from a recipe. Read-only, never sent anywhere. */
@Serializable
data class CookingRecipe(
    val title: String,
    val portions: Int,
    val ingredients: List<String>,
    val equipment: List<String>,
    val steps: List<String>,
    /** Per-step detail when the sheet has them, aligned with [steps]; empty otherwise. */
    val stepDetails: List<StepDetail?> = emptyList(),
    /** For each step, the ingredients its text names. */
    val namedIngredients: List<List<String>> = emptyList(),
) {
    /** The detail of step [stepNumber] (1-based), null when the sheet has none. */
    fun detailFor(stepNumber: Int): StepDetail? = stepDetails.getOrNull(stepNumber - 1)

    fun ingredientsFor(stepNumber: Int): List<String> =
        detailFor(stepNumber)?.ingredients?.ifEmpty { null } ?: namedIngredients.getOrNull(stepNumber - 1).orEmpty()

    /** The timer step [stepNumber] offers: the sheet's own, else a duration written in its text. */
    fun timerSecondsFor(stepNumber: Int): Int? =
        detailFor(stepNumber)?.timerSeconds ?: steps.getOrNull(stepNumber - 1)?.let(StepDurations::detect)

    companion object {
        /** Null when there is nothing to cook along with: no sheet, or no written step. */
        fun from(title: String, sheet: TechnicalSheet?, portions: Int? = null): CookingRecipe? {
            if (sheet == null) return null
            // A blank step is dropped together with its detail, so the two lists stay aligned.
            val kept = sheet.preparation.mapIndexed { index, text -> text.trim() to sheet.stepDetails?.getOrNull(index) }
                .filter { (text, _) -> text.isNotEmpty() }
            if (kept.isEmpty()) return null
            val wanted = portions ?: sheet.portions
            val steps = kept.map { it.first }
            return CookingRecipe(
                title, wanted, sheet.ingredients.map { it.said(sheet.portions, wanted) },
                sheet.equipment.map { it.trim() }.filter { it.isNotEmpty() }, steps,
                if (sheet.stepDetails == null) emptyList() else kept.map { it.second },
                steps.map { step -> ingredientsIn(step, sheet.ingredients).map { it.said(sheet.portions, wanted) } },
            )
        }
    }
}

/** "20 cl de crème fraîche", "4 courgettes", "sel". */
fun Ingredient.said(from: Int, to: Int): String {
    val what = name.trim().replaceFirstChar(Char::lowercase)
    val amount = amount(from, to)
    val base = when {
        amount.isEmpty() -> what
        unit.isBlank() && !amount.isMeasure() -> "$amount $what"
        plain(what).firstOrNull() in setOf('a', 'e', 'i', 'o', 'u', 'y', 'h') -> "$amount d’$what"
        else -> "$amount de $what"
    }
    return if (note.isBlank()) base else "$base (${note.trim()})"
}

private val numbers = setOf("un", "une", "deux", "trois", "quatre", "cinq", "six", "huit", "dix", "douze", "demi", "demie", "quelques", "environ", "petit", "petite", "gros", "grosse")

/** "une pincée" is followed by "de"; "un demi" and "2 à 3" are not. */
private fun String.isMeasure(): Boolean = plain(this).split(' ').last().let { last -> last.all(Char::isLetter) && last !in numbers }

/** Names that say how much of something: the food comes after ("gousse d'ail", "blanc de poulet"). */
private val measures = setOf("blanc", "filet", "gousse", "escalope", "tranche", "cuisse", "pave", "branche", "feuille", "botte", "brin",
    "boite", "steak", "morceau", "brique", "sachet", "tete", "zeste", "jus")
private val smallWords = setOf("de", "du", "des", "d", "la", "le", "les", "l", "a", "au", "aux", "en")
private val notLetters = Regex("[^a-z]+")

private fun words(text: String) = plain(text).split(notLetters).filter { it.isNotEmpty() && it !in smallWords }
    .map { if (it.length > 3) it.trimEnd('s', 'x') else it }

/** The ingredients a step names, by their main word. A guess that only adds a reminder: the step's text stays whole. */
fun ingredientsIn(step: String, ingredients: List<Ingredient>): List<Ingredient> {
    val said = words(step).toSet()
    return ingredients.filter { ingredient ->
        val name = words(ingredient.name)
        val main = if (name.size > 1 && name.first() in measures) name[1] else name.firstOrNull()
        main != null && main in said
    }
}
