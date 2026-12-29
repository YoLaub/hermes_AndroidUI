"""The description of a scene: what must be known to draw it, build it or film it (SPEC-ecriture-hermes §3.10)."""
from typing import Iterable

from story.sheets import said_by_sheets

DETAILS = {"opening": "Avant", "trigger": "Ce qui déclenche", "shifts": "Ce qui change dans le décor",
           "mood": "Ambiance", "setting": "Décor", "play": "Ce que fait le joueur", "outfits": "Tenues",
           "props": "Objets et outils", "weapons": "Armes", "sounds": "Sons"}
WORDS = {"opening": "ce qui se passe avant", "trigger": "ce qui déclenche la scène", "shifts": "ce qui change dans le décor",
         "mood": "l'ambiance", "setting": "le décor", "play": "ce que fait le joueur", "outfits": "les tenues",
         "props": "les objets et outils", "weapons": "les armes", "sounds": "les sons"}
OPENING = ("opening", "trigger", "shifts")  # a scene is never described by its event alone (SPEC-dossier §4.1)
_PROSE = (*OPENING, "mood", "setting")  # the rest of a text is in its sentences


def needed_for(format: str) -> list[str]:
    if format in ("short_story", "novel"):
        return list(_PROSE)
    return [name for name in DETAILS if name != "play" or format == "game"]


def missing_in(scene: dict, format: str, first: bool = False, sheets: Iterable = ()) -> list[str]:
    """The boxes still to fill. A scene whole but for its opening was described before openings were asked: it is not opened
    again, unless it is the first of the story, the one everybody sees. What its sheets say is not asked again."""
    said = said_by_sheets(scene, list(sheets), format)
    missing = [name for name in needed_for(format) if name not in said and not (scene.get(name) or "").strip()]
    return missing if first or not set(missing) <= set(OPENING) else []


def to_describe(scenes: list, format: str, sheets: Iterable = ()) -> list[tuple]:
    """Index of each scene still to describe, and its missing boxes."""
    found = [(n, missing_in(scene, format, n == 0, sheets)) for n, scene in enumerate(scenes)]
    return [(n, names) for n, names in found if names] if format else []
