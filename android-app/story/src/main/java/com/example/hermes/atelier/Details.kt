package com.example.hermes.atelier

import com.example.hermes.atelier.data.Scene

/** One box of the description of a scene (spec §3.10). [key]: its name on the relay. */
enum class Detail(val key: String, val label: String, val hint: String, val of: (Scene) -> String, val into: (Scene, String) -> Scene) {
    Opening("opening", "Avant", "où l'on est, ce que fait le personnage quand rien n'est encore arrivé", { it.opening }, { scene, text -> scene.copy(opening = text) }),
    Trigger("trigger", "Ce qui déclenche", "un geste, un son, quelqu'un qui arrive, un choix", { it.trigger }, { scene, text -> scene.copy(trigger = text) }),
    Shifts("shifts", "Ce qui change dans le décor", "qui apparaît et comment, ce qui bouge, casse ou s'éteint", { it.shifts }, { scene, text -> scene.copy(shifts = text) }),
    Mood("mood", "Ambiance", "lumière, couleurs, météo", { it.mood }, { scene, text -> scene.copy(mood = text) }),
    Setting("setting", "Décor", "taille, matières, ce qu'on y voit et ce que ça raconte", { it.setting }, { scene, text -> scene.copy(setting = text) }),
    Play("play", "Ce que fait le joueur", "son but, ce qui le menace", { it.play }, { scene, text -> scene.copy(play = text) }),
    Outfits("outfits", "Tenues", "qui porte quoi, dans quel état", { it.outfits }, { scene, text -> scene.copy(outfits = text) }),
    Props("props", "Objets et outils", "et qui s'en sert", { it.props }, { scene, text -> scene.copy(props = text) }),
    Weapons("weapons", "Armes", "qui les porte, ou aucune", { it.weapons }, { scene, text -> scene.copy(weapons = text) }),
    Sounds("sounds", "Sons", "bruits, musique, silence", { it.sounds }, { scene, text -> scene.copy(sounds = text) }),
}

fun detailsFor(format: String?): List<Detail> = Detail.entries.filter { it != Detail.Play || format == "game" }
