"""What a place or a character looks like, said once for all their scenes (SPEC-dossier §3).

A scene names its place and its people in words: a sheet holds every name it goes by in the scenes, so that one name
settled once serves all the scenes that use it, and those written later.
"""
import json
from typing import Optional

from story.text import normalise

SHEET_KINDS = ("place", "character")
BOXES = {
    "place": {"size": "Taille", "materials": "Matières", "light": "Lumière et couleurs", "traces": "Ce qui raconte le lieu",
              "far": "Ce qu'on voit au loin", "weather": "Météo", "sounds": "Sons", "layout": "Plan du lieu"},
    "character": {"body": "Corps et âge", "face": "Visage", "outfit": "Tenue", "moves": "Façon de bouger", "voice": "Voix",
                  "wants": "Ce que le personnage veut", "hides": "Ce que le personnage cache", "speech": "Façon de parler"},
}
_WORDS = {"size": "la taille", "materials": "les matières", "light": "la lumière et les couleurs", "traces": "ce qui raconte le lieu",
          "body": "le corps et l'âge", "face": "le visage", "outfit": "la tenue", "wants": "ce que le personnage veut", "hides": "ce que le personnage cache"}
_NEEDED = {"place": ("size", "materials", "light", "traces"), "character": ("body", "face", "outfit")}
OFTEN = 3  # scenes: a sheet used less is not worth a second question
FEW_WORDS = 7  # « Une tenue sobre. » says nothing to who must draw it; counted on real sheets
_NOT_NAMED = ("un ", "une ", "des ")
SHARED = 2  # scenes: what is seen in one scene only is described there


def needed_for(kind: str, format: str) -> list[str]:
    inside = ("wants", "hides") if kind == "character" and format in ("short_story", "novel") else ()
    return [*_NEEDED[kind], *inside]


def sheet_of(row: dict) -> dict:
    return {**{k: row[k] for k in ("id", "kind", "title", "origin")}, **json.loads(row["fields"]), "asked": json.loads(row["asked"])}


def text_of(kind: str, boxes: dict, names: list) -> str:
    lines = [f"{label} : {boxes[name]}" for name, label in BOXES[kind].items() if boxes.get(name)]
    return "\n".join([*lines, *([f"Autres noms : {', '.join(names)}"] if names else [])])


def missing_in_sheet(sheet: dict, format: str) -> list[str]:
    return [name for name in needed_for(sheet["kind"], format) if not (sheet["boxes"].get(name) or "").strip()]


def find_sheet(sheets: list, kind: str, name: str) -> Optional[dict]:
    key = normalise(name or "")
    return next((s for s in sheets if key and s["kind"] == kind and key in map(normalise, (s["title"], *s["names"]))), None)


def named_in(scene: dict, kind: str) -> list[str]:
    return [name for name in ([scene.get("place") or ""] if kind == "place" else scene.get("who") or []) if normalise(name)]


def names_used(scenes: list, kind: str) -> dict[str, tuple]:
    """Each name as it is first written, and the index of its scenes."""
    found: dict[str, tuple] = {}
    for n, scene in enumerate(scenes):
        for name in named_in(scene, kind):
            known = found.setdefault(normalise(name), (name.strip(), []))[1]
            if n not in known:
                known.append(n)
    return found


def scenes_of(sheet: dict, scenes: list) -> list[int]:
    return [n for n, scene in enumerate(scenes) if any(find_sheet([sheet], sheet["kind"], name) for name in named_in(scene, sheet["kind"]))]


def sheets_of(scene: dict, sheets: list, kind: str) -> list[dict]:
    found = []
    for name in named_in(scene, kind):
        sheet = find_sheet(sheets, kind, name)
        if sheet and sheet not in found:
            found.append(sheet)
    return found


def wanted(scenes: list, sheets: list, format: Optional[str]) -> list[dict]:
    """The sheets the plan needs, made or not: those that serve several scenes, the most used first."""
    result = []
    for kind in SHEET_KINDS if format else ():
        found = [{"kind": kind, "name": s["title"], "sheet": s, "scenes": scenes_of(s, scenes), "missing": missing_in_sheet(s, format)}
                 for s in sheets if s["kind"] == kind]
        found += [{"kind": kind, "name": name, "sheet": None, "scenes": where, "missing": needed_for(kind, format)}
                  for name, where in names_used(scenes, kind).values() if not find_sheet(sheets, kind, name)]
        result += sorted((item for item in found if len(item["scenes"]) >= SHARED), key=lambda item: -len(item["scenes"]))
    return result


def vague_sheet(scenes: list, sheets: list, format: Optional[str]) -> Optional[dict]:
    """The most used sheet with boxes too short to draw from, once everything is filled. Each box is raised once (§6)."""
    needed = wanted(scenes, sheets, format)
    if any(item["missing"] for item in needed):
        return None
    for item in sorted(needed, key=lambda item: -len(item["scenes"])):
        sheet = item["sheet"]
        vague = [name for name in needed_for(sheet["kind"], format)
                 if name not in sheet["asked"] and len(normalise(sheet["boxes"][name]).split()) < FEW_WORDS]
        if vague and len(item["scenes"]) >= OFTEN:
            return {"sheet": sheet, "boxes": vague}
    return None


def place_to_split(scenes: list, sheets: list) -> Optional[dict]:
    """« Une rue », in many scenes: a place without a name of its own is often several places."""
    for name, where in sorted(names_used(scenes, "place").values(), key=lambda found: -len(found[1])):
        sheet = find_sheet(sheets, "place", name)
        if len(where) >= OFTEN and f"{normalise(name)} ".startswith(_NOT_NAMED) and not (sheet and "names" in sheet["asked"]):
            return {"name": name, "scenes": where, "sheet": sheet}
    return None


def said_by_sheets(scene: dict, sheets: list, format: str) -> set[str]:
    """The boxes of a scene that whole sheets already answer."""
    def whole(kind: str) -> bool:
        names = named_in(scene, kind)
        found = [find_sheet(sheets, kind, name) for name in names]
        return bool(names) and all(sheet and not missing_in_sheet(sheet, format) for sheet in found)
    return {box for box, kind in (("setting", "place"), ("outfits", "character")) if whole(kind)}


def missing_words(item: dict) -> str:
    """One thing left, as the person reads it."""
    if item["sheet"] is None:
        return f"« {item['name']} », dans {len(item['scenes'])} scènes : pas encore de fiche."
    names = [_WORDS[name] for name in item["missing"]]
    return f"« {item['name']} » : il manque {' et '.join(filter(None, [', '.join(names[:-1]), names[-1]]))}."
