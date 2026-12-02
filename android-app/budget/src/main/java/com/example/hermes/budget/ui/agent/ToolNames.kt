package com.example.hermes.budget.ui.agent

/** Readable names for Mario's tools in the chat; unknown tools keep their technical name. */
object ToolNames {
    private val labels = mapOf(
        "budget_add_transaction" to "Ajout d'une opération",
        "budget_update_transaction" to "Correction d'une opération",
        "budget_add_transactions_from_import" to "Import d'un relevé",
        "budget_create_category" to "Création d'une catégorie",
        "budget_update_category" to "Modification d'une catégorie",
        "budget_merge_categories" to "Fusion de catégories",
        "budget_delete_category" to "Suppression d'une catégorie",
        "budget_reclassify" to "Reclassement",
        "budget_upsert_recurring" to "Opération récurrente",
        "budget_upsert_goal" to "Objectif d'épargne",
        "budget_upsert_account" to "Compte",
        "budget_add_category_rule" to "Règle de catégorie",
        "budget_undo" to "Annulation",
        "budget_confirm" to "Validation",
        "budget_list_categories" to "Lecture des catégories",
        "budget_query_transactions" to "Lecture des opérations",
        "budget_list_accounts" to "Lecture des comptes",
        "budget_get_forecast" to "Prévision",
    )

    /** Hermes prefixes MCP tools with the server name ("mcp_budget_budget_add_transaction"): match the end. */
    fun label(tool: String): String =
        labels.entries.filter { tool == it.key || tool.endsWith("_" + it.key) }.maxByOrNull { it.key.length }?.value
            ?: tool
}
