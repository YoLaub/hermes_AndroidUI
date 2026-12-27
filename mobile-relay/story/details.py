"""The description of a scene: what must be known to draw it, build it or film it (SPEC-ecriture-hermes §3.10)."""

DETAILS = {"mood": "Ambiance", "setting": "Décor", "play": "Ce que fait le joueur", "outfits": "Tenues",
           "props": "Objets et outils", "weapons": "Armes", "sounds": "Sons"}
WORDS = {"mood": "l'ambiance", "setting": "le décor", "play": "ce que fait le joueur", "outfits": "les tenues",
         "props": "les objets et outils", "weapons": "les armes", "sounds": "les sons"}
_PROSE = ("mood", "setting")  # the rest of a text is in its sentences


def needed_for(format: str) -> list[str]:
    if format in ("short_story", "novel"):
        return list(_PROSE)
    return [name for name in DETAILS if name != "play" or format == "game"]


def missing_in(scene: dict, format: str) -> list[str]:
    return [name for name in needed_for(format) if not (scene.get(name) or "").strip()]
