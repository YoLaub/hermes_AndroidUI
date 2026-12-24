package com.example.hermes.features.chat

/** What to tell the user when an answer had no effect, or null when there is nothing to say. */
fun unansweredApproval(result: Result<Boolean>, approved: Boolean): String? = when {
    result.isFailure -> "Ta réponse n’est pas arrivée au serveur : ${result.exceptionOrNull()?.localizedMessage ?: "erreur inconnue"}"
    result.getOrThrow() || !approved -> null
    else -> "Trop tard : cette demande avait expiré ou avait déjà une réponse. L’action n’a pas été autorisée ici."
}
