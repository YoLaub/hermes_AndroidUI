package com.example.hermes.atelier

/** One box of a sheet. [key]: its name on the relay (story/sheets.py). */
data class Box(val key: String, val label: String, val hint: String, private val need: Need = Need.Never) {
    enum class Need { Always, InABook, Never }

    fun neededFor(format: String?): Boolean = need == Need.Always || need == Need.InABook && format in listOf("novel", "short_story")
}

/** What is said once, for all the scenes (SPEC-dossier §3). */
enum class SheetKind(val key: String, val plural: String, val one: String, val boxes: List<Box>) {
    Place("place", "Lieux", "la fiche d'un lieu", listOf(
        Box("size", "Taille", "hauteur, largeur, on s'y sent serré ou perdu", Box.Need.Always),
        Box("materials", "Matières", "de quoi c'est fait, neuf ou usé", Box.Need.Always),
        Box("light", "Lumière et couleurs", "d'où vient la lumière, quelles couleurs dominent", Box.Need.Always),
        Box("traces", "Ce qui raconte le lieu", "trois choses qui disent ce qui s'est passé ici", Box.Need.Always),
        Box("far", "Ce qu'on voit au loin", "par une fenêtre, à l'horizon"),
        Box("weather", "Météo", "vent, pluie, chaleur"),
        Box("sounds", "Sons", "ce qu'on entend quand personne ne parle"),
        Box("layout", "Plan du lieu", "par où on entre, ce qu'il y a au centre"))),
    Character("character", "Personnages", "la fiche d'un personnage", listOf(
        Box("body", "Corps et âge", "âge, taille, carrure, un détail qu'on n'oublie pas", Box.Need.Always),
        Box("face", "Visage", "traits, cheveux, regard", Box.Need.Always),
        Box("outfit", "Tenue", "les habits de tous les jours, dans quel état", Box.Need.Always),
        Box("wants", "Ce que le personnage veut", "au fond, pas seulement dans une scène", Box.Need.InABook),
        Box("hides", "Ce que le personnage cache", "aux autres, ou à soi-même", Box.Need.InABook),
        Box("moves", "Façon de bouger", "lente, brusque, de travers"),
        Box("voice", "Voix", "grave, cassée, trop douce"),
        Box("speech", "Façon de parler", "mots qui reviennent, silences")));

    companion object {
        fun of(key: String): SheetKind = entries.first { it.key == key }
    }
}
