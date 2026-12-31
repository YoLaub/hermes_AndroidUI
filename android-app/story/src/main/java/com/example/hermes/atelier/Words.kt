package com.example.hermes.atelier

import com.example.hermes.atelier.data.Advice
import com.example.hermes.atelier.data.Story
import com.example.hermes.atelier.data.StoryApi

/** The formats in the order of the mock-ups, with what each one asks for. */
val FORMATS = listOf(
    "short_story" to "un seul effet, une seule bascule",
    "novel" to "l'essentiel se passe dans les personnages",
    "film" to "un grand trajet, qui se voit à l'image",
    "series" to "une situation qui recrée des problèmes",
    "game" to "l'intérêt vient de ce que le joueur fait ou choisit",
)

fun formatName(format: String?): String = when (format) {
    "short_story" -> "Nouvelle"
    "novel" -> "Roman"
    "film" -> "Film"
    "series" -> "Série"
    "game" -> "Jeu"
    else -> "Format à trouver"
}

/** The size offered first for a form: the agent's if it gave one, else a usual one. The person changes it. */
fun firstSize(format: String, advice: Advice?): Int = when (format) {
    advice?.format -> advice.size
    advice?.second -> advice.sizeSecond
    else -> null
} ?: when (format) { "short_story" -> 5; "novel" -> 30; "film" -> 40; else -> 15 }

/** One scene more or less up to twenty, then five at a time. */
fun nextSize(size: Int, way: Int): Int =
    (if (way > 0) (if (size < 20) size + 1 else size / 5 * 5 + 5) else if (size <= 20) size - 1 else (size - 1) / 5 * 5).coerceIn(1, 300)

/** Where a story can be developed: the id the relay knows, a name, and what the export holds. */
fun supportsFor(format: String?): List<Triple<String, String, String>> {
    val document = Triple("document", "Document à lire", "toute l'histoire, sans fichier technique")
    return if (format == "game") listOf(
        Triple("unity", "Unity", "les scènes et leurs choix, avec le code C# pour les lire"),
        Triple("godot", "Godot", "les scènes et leurs choix dans un fichier de données"),
        Triple("web", "Site web ou application", "les scènes et leurs choix dans un fichier de données"),
        Triple("twine", "Twine", "une carte jouable, à importer dans Twine"),
        document,
    ) else listOf(document, Triple("web", "Document et données", "avec un fichier qu'un programme peut lire"))
}

/** Every trouble in plain words, never a code. */
fun troubleText(error: Throwable): String = when (error) {
    is StoryApi.TokenRejected -> "Le code d'accès n'est plus valable. Change-le dans les réglages."
    is StoryApi.Refused -> when (error.code) {
        "STORY_UNDO_REFUSED" -> "L'histoire a changé depuis : je ne peux plus annuler."
        "STORY_BUSY" -> "L'agent répond déjà dans cette histoire."
        "STORY_NOT_FOUND" -> "Cet élément n'existe plus."
        "INVALID_ARGUMENTS" -> "Ce contenu n'a pas pu être enregistré."
        else -> "Le serveur ne répond pas correctement. Réessaie dans un moment."
    }
    else -> "Pas de réseau. Réessaie quand il revient."
}

/** Three active stories: opening a fourth is announced, never forbidden (spec §3.2). */
fun tooMany(stories: List<Story>): Boolean = stories.count { it.state == "active" } >= 3

/** Colour and pattern of a story, among four of each: sixteen stories in a row look different. */
data class Mark(val colour: Int, val pattern: Int)

fun markOf(mark: Int): Mark = Mark(mark % 4, (mark / 4 + mark) % 4)

fun initialOf(title: String): String = title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"

private val MONTHS = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")

/** « 24 décembre », on the phone's clock; empty if the relay's date cannot be read. */
fun dayOf(iso: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String = runCatching {
    java.time.OffsetDateTime.parse(iso).atZoneSameInstant(zone).let { "${it.dayOfMonth} ${MONTHS[it.monthValue - 1]}" }
}.getOrDefault("")

/** What was done when a change through the story is applied. */
fun appliedText(chosen: Int, skipped: Int): String {
    if (chosen == 0) return "Changement abandonné."
    val applied = chosen - skipped
    val said = if (applied > 1) "$applied changements appliqués." else "$applied changement appliqué."
    return if (skipped == 0) said else "$said $skipped laissé${if (skipped > 1) "s" else ""} : retouché depuis."
}
