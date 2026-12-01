package com.example.hermes.budget.agent

import com.example.hermes.budget.overview.ChangeGroup
import com.example.hermes.budget.overview.Impact
import com.example.hermes.budget.ui.Money

/** Receipts and validation impacts in French, from the relay's own figures (never from Mario's text). */
object Receipts {
    private enum class Gender { F, M }

    private data class Noun(val singular: String, val plural: String, val gender: Gender, val insertVerb: String)

    private val nouns = linkedMapOf(
        "category" to Noun("catégorie", "catégories", Gender.F, "créé"),
        "account" to Noun("compte", "comptes", Gender.M, "créé"),
        "transactions" to Noun("opération", "opérations", Gender.F, "ajouté"),
        "recurring" to Noun("opération récurrente", "opérations récurrentes", Gender.F, "créé"),
        "goal" to Noun("objectif", "objectifs", Gender.M, "créé"),
        "category_rule" to Noun("règle", "règles", Gender.F, "créé"),
    )
    private val verbs = mapOf("update" to "modifié", "delete" to "supprimé")

    fun describe(group: ChangeGroup): String {
        val parts = mutableListOf<String>()
        val entities = nouns.keys.filter { it in group.counts } + group.counts.keys.filterNot { it in nouns }
        for (entity in entities) {
            val noun = nouns[entity] ?: Noun(entity, entity, Gender.F, "créé")
            for (op in listOf("insert", "update", "delete")) {
                val n = group.counts[entity]?.get(op) ?: continue
                val verb = if (op == "insert") noun.insertVerb else verbs.getValue(op)
                parts += "$n ${if (n > 1) noun.plural else noun.singular} ${agree(verb, noun.gender, n > 1)}"
            }
        }
        val text = parts.joinToString(", ")
        return if (group.amount != 0L) "$text · ${Money.format(group.amount)}" else text
    }

    fun impact(impact: Impact): String {
        val rows = "${impact.rows} ${if (impact.rows > 1) "opérations" else "opération"}"
        if (impact.rows == 0) return rows
        val period = when {
            impact.from == null || impact.to == null -> null
            impact.from == impact.to -> "le ${date(impact.from)}"
            else -> "du ${date(impact.from)} au ${date(impact.to)}"
        }
        return listOfNotNull(rows, period, Money.format(impact.amount)).joinToString(" · ")
    }

    private fun agree(participle: String, gender: Gender, plural: Boolean): String =
        participle + (if (gender == Gender.F) "e" else "") + (if (plural) "s" else "")

    private fun date(iso: String): String = iso.split("-").reversed().joinToString("/")
}
