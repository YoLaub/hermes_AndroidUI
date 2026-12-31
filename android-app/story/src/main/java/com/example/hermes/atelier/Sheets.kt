package com.example.hermes.atelier

/** One box of a sheet. [key]: its name on the relay (story/sheets.py). */
data class Box(val key: String, val label: String, val hint: String, private val need: Need = Need.Never, val gameOnly: Boolean = false) {
    enum class Need { Always, InABook, Never }

    fun neededFor(format: String?): Boolean = need == Need.Always || need == Need.InABook && format in listOf("novel", "short_story")
}

/** What is said once, for all the scenes (SPEC-dossier §3). */
enum class SheetKind(val key: String, val plural: String, val one: String, val boxes: List<Box>, private val gameOnly: Boolean = false) {
    Rules("rules", "Règles du jeu", "les règles du jeu", listOf(
        Box("death", "Ce que coûte la mort", "où l'on repart, ce qu'on perd", Box.Need.Always),
        Box("kept", "Ce qu'on garde", "d'une mort ou d'une partie à l'autre", Box.Need.Always),
        Box("harder", "Ce qui devient plus dur, et quand", "les ennemis, les lieux, les ressources", Box.Need.Always),
        Box("runs", "Ce qui change d'une partie à l'autre", "chemins, ennemis, histoire", Box.Need.Always),
        Box("win", "Comment on gagne", "la fin, ou les fins", Box.Need.Always),
        Box("controls", "Avec quoi on joue", "clavier et souris, manette, tactile", Box.Need.Always),
        Box("limits", "Ce que le héros peut, et ne fait jamais", "sa force, ses gestes, ce qui serait faux de sa part", Box.Need.Always),
        Box("crude", "Jusqu'où va la crudité", "sang, violence, corps"),
        Box("pickups", "Ce qu'on ramasse et échange", "objets, à qui on les donne, contre quoi"),
        Box("gauge", "La jauge qui change le monde", "ce qui la fait monter ou baisser, ce qu'elle change"),
        Box("replay", "Ce qu'on n'apprend qu'en recommençant", "ce que la partie suivante révèle"),
        Box("messages", "Comment le jeu parle au joueur", "texte à l'écran, écrit dans le décor, voix")), gameOnly = true),
    Place("place", "Lieux", "la fiche d'un lieu", listOf(
        Box("size", "Taille", "hauteur, largeur, on s'y sent serré ou perdu", Box.Need.Always),
        Box("materials", "Matières", "de quoi c'est fait, neuf ou usé", Box.Need.Always),
        Box("light", "Lumière et couleurs", "d'où vient la lumière, quelles couleurs dominent", Box.Need.Always),
        Box("traces", "Ce qui raconte le lieu", "trois choses qui disent ce qui s'est passé ici", Box.Need.Always),
        Box("far", "Ce qu'on voit au loin", "par une fenêtre, à l'horizon"),
        Box("weather", "Météo", "vent, pluie, chaleur"),
        Box("sounds", "Sons", "ce qu'on entend quand personne ne parle"),
        Box("layout", "Plan du lieu", "par où on entre, ce qu'il y a au centre"),
        Box("effect", "Ce que le lieu fait au joueur", "ralentit, aveugle, brûle, ment", gameOnly = true))),
    Character("character", "Personnages", "la fiche d'un personnage", listOf(
        Box("body", "Corps et âge", "âge, taille, carrure, un détail qu'on n'oublie pas", Box.Need.Always),
        Box("face", "Visage", "traits, cheveux, regard", Box.Need.Always),
        Box("outfit", "Tenue", "les habits de tous les jours, dans quel état", Box.Need.Always),
        Box("wants", "Ce que le personnage veut", "au fond, pas seulement dans une scène", Box.Need.InABook),
        Box("hides", "Ce que le personnage cache", "aux autres, ou à soi-même", Box.Need.InABook),
        Box("moves", "Façon de bouger", "lente, brusque, de travers"),
        Box("voice", "Voix", "grave, cassée, trop douce"),
        Box("speech", "Façon de parler", "mots qui reviennent, silences"))),
    Enemy("enemy", "Ennemis", "la fiche d'un ennemi", listOf(
        Box("look", "Apparence", "ce qu'on voit d'abord, matières, couleurs", Box.Need.Always),
        Box("size", "Taille face au joueur", "aux genoux, à hauteur d'yeux, bien au-dessus", Box.Need.Always),
        Box("moves", "Façon de bouger", "lente, par bonds, en rampant", Box.Need.Always),
        Box("behaviour", "Comportement", "attend, traque, fuit, appelle les autres", Box.Need.Always),
        Box("attacks", "Attaques", "le geste qui prévient, puis le coup", Box.Need.Always),
        Box("hurt", "Réaction aux coups", "recule, hurle, perd un morceau", Box.Need.Always),
        Box("weak", "Point faible", "où et comment le toucher"),
        Box("count", "Combien", "seul, en meute, sans fin"),
        Box("dies", "Sa mort", "comment il tombe, ce qu'il reste")), gameOnly = true),
    Boss("boss", "Boss", "la fiche d'un boss", listOf(
        Box("look", "Apparence", "ce qu'on voit d'abord, matières, couleurs", Box.Need.Always),
        Box("size", "Taille face au joueur", "aux genoux, à hauteur d'yeux, bien au-dessus", Box.Need.Always),
        Box("moves", "Façon de bouger", "lente, par bonds, en rampant", Box.Need.Always),
        Box("behaviour", "Comportement", "attend, traque, fuit, appelle les autres", Box.Need.Always),
        Box("attacks", "Attaques", "le geste qui prévient, puis le coup", Box.Need.Always),
        Box("hurt", "Réaction aux coups", "recule, hurle, perd un morceau", Box.Need.Always),
        Box("weak", "Point faible", "où et comment le toucher"),
        Box("count", "Combien", "seul, en meute, sans fin"),
        Box("dies", "Sa mort", "comment il tombe, ce qu'il reste"),
        Box("lair", "Son lieu", "où on le rencontre", Box.Need.Always),
        Box("phases", "Phases", "ce qui change quand il faiblit", Box.Need.Always),
        Box("arena", "Arène", "forme, abris, pièges"),
        Box("finish", "Comment on l'achève", "le dernier geste, la dernière image")), gameOnly = true);

    /** Sheets of a game show in a game, and wherever some were made before the form changed. */
    fun shownIn(format: String?, made: Int): Boolean = !gameOnly || format == "game" || made > 0

    /** A box of games only is kept on screen once it holds something. */
    fun boxesFor(format: String?, filled: Set<String> = emptySet()): List<Box> = boxes.filter { !it.gameOnly || format == "game" || it.key in filled }

    /** Under which kind the relay lists the names of the scenes that no sheet holds. */
    val namesKey: String? get() = when (this) { Rules -> null; Place -> "place"; else -> "character" }

    /** One name in a scene has one sheet among these: in a game it can be turned into another. */
    fun turnsInto(format: String?): List<SheetKind> = if (format == "game" && this in WHO) WHO - this else emptyList()

    /** What the person sends to work on a sheet with the agent. */
    fun talk(name: String): String = when (this) {
        Rules -> "Faisons les règles du jeu."
        Place -> "Faisons la fiche du lieu « $name »."
        Character -> "Faisons la fiche du personnage « $name »."
        Enemy -> "Faisons la fiche de l'ennemi « $name »."
        Boss -> "Faisons la fiche du boss « $name »."
    }

    companion object {
        private val WHO get() = listOf(Character, Enemy, Boss)

        fun of(key: String): SheetKind = entries.first { it.key == key }
    }
}
