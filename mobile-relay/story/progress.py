"""How far a story is, and what is left before its plan is complete (SPEC-ecriture-hermes §3.9).

Everything is counted from the notebook: the agent is told what is left, it never decides that the plan is complete.
"""
from typing import Iterable

from story.details import WORDS, to_describe
from story.sheets import SHEET_KINDS, missing_words, wanted
from story.text import normalise

CORE = (("envie", "Qui veut quoi"), ("obstacle", "Ce qui l'empêche"),
        ("bascule", "Ce qui change"), ("fin", "La fin"))
_FIELDS = (("place", "le lieu"), ("who", "qui est là"), ("wants", "ce que chacun veut"), ("changes", "ce qui change"))


def _count(number: int, word: str) -> str:
    return f"{number} {word}{'s' if number > 1 else ''}"


def _item(kind: str, text: str, scene_id=None, to=None) -> dict:
    """`scene_id`: the scene concerned; `to`: the missing scene that paths lead to."""
    return {"kind": kind, "text": text, "scene_id": scene_id, "to": to}


def progress_of(story: dict, entries: list, scenes: list, sheets: Iterable = ()) -> dict:
    known = {normalise(e["title"]) for e in entries if e["kind"] == "core"}
    core = [{"name": name, "text": text, "known": name in known} for name, text in CORE]
    stage = "plan" if story["format"] else "format" if story["core_ready"] else "core"
    links = _links(scenes) if story["format"] == "game" else []
    needed = wanted(scenes, list(sheets), story["format"])
    sheets_left = [item for item in needed if item["missing"]]
    to_describe = _to_describe(story["format"], scenes, sheets) if story["format"] else []
    described = len(scenes) - len(to_describe) if story["format"] else 0
    if stage == "core":
        left = [_item("core", f"{point['text']}.") for point in core if not point["known"]]
        line = f"Le cœur · {_count(len(core) - len(left), 'point')} sur {len(core)}"
    elif stage == "format":
        left, line = [_item("format", "Choisir la forme de l'histoire.")], "La forme · à choisir"
    else:
        left = _left(story, scenes, links)
        line = _line(story, scenes, links, left) if left else _described_line(story["format"], described, len(scenes), len(needed), len(sheets_left))
    return {"stage": stage, "complete": stage == "plan" and not left, "line": line, "core": core, "scenes": len(scenes),
            "target": story["target"], "paths": len(links), "paths_closed": sum(end is not None for _, _, end in links),
            "reachable": len(_reached(links, {0})) if story["format"] == "game" and scenes else None, "left": left,
            "described": described, "to_describe": to_describe,
            "sheets": {kind: found for kind in SHEET_KINDS
                       if (found := _family(kind, needed))["total"] or kind in ("place", "character")} if story["format"] else {},
            "sheets_left": [{"kind": "sheet", "text": missing_words(item), "sheet_kind": item["kind"], "name": item["name"],
                             "sheet_id": item["sheet"]["id"] if item["sheet"] else None} for item in sheets_left]}


def _family(kind: str, needed: list) -> dict:
    ours = [item for item in needed if item["kind"] == kind]
    return {"done": sum(not item["missing"] for item in ours), "total": len(ours)}


def _sentence(names: list[str]) -> str:
    return " et ".join(filter(None, [", ".join(names[:-1]), names[-1]]))


def _to_describe(format: str, scenes: list, sheets: Iterable) -> list[dict]:
    return [_item("describe", f"« {scenes[n]['title']} » : il manque {_sentence([WORDS[name] for name in names])}.", scenes[n].get("id"))
            for n, names in to_describe(scenes, format, sheets)]


def _described_line(format: str, described: int, total: int, sheets: int, sheets_left: int) -> str:
    if described == total and sheets_left:
        return f"Scènes décrites · {_count(sheets - sheets_left, 'fiche')} sur {sheets}"
    if described == total:
        return "Prêt à écrire" if format in ("short_story", "novel") else "Prêt à développer"
    return f"Plan complet · {_count(described, 'scène')} sur {total} décrite{'s' if described > 1 else ''}"


def _links(scenes: list) -> list[tuple]:
    """Every choice of a game: the scene it leaves, the title it names, the scene it reaches or None."""
    places = {normalise(scene["title"]): index for index, scene in reversed(list(enumerate(scenes)))}
    return [(index, choice["to"], places.get(normalise(choice["to"])))
            for index, scene in enumerate(scenes) for choice in scene.get("choices", [])]


def _filled(value) -> bool:
    return bool(value.strip() if isinstance(value, str) else value)


def _left(story: dict, scenes: list, links: list) -> list[dict]:
    left = []
    if story["format"] == "game" and scenes:
        left += _broken_paths(scenes, links)
    for scene in scenes:
        missing = [name for field, name in _FIELDS if not _filled(scene.get(field))]
        if missing:
            left.append(_item("fields", f"« {scene['title']} » : il manque {_sentence(missing)}.", scene.get("id")))
    target = story["target"]
    if target and len(scenes) < target:
        left.append(_item("scenes", f"Encore {_count(target - len(scenes), 'scène')} à trouver."))
    elif not scenes:
        left.append(_item("scenes", "Trouver la première scène."))
    elif not target and story["format"] != "game":
        left.append(_item("size", "Choisir une taille, pour savoir quand le plan est complet."))
    return left


def _broken_paths(scenes: list, links: list) -> list[dict]:
    missing: dict[str, list] = {}
    for _, to, end in links:
        if end is None:
            missing.setdefault(normalise(to), []).append(to)
    found = [_item("path", f"« {names[0]} » n'existe pas encore : "
                   f"{_count(len(names), 'chemin')} y {'mènent' if len(names) > 1 else 'mène'}.", to=names[0])
             for names in missing.values()]
    if len(scenes) > 1 and not scenes[0].get("choices"):
        found.append(_item("start", f"La première scène, « {scenes[0]['title']} », ne mène à aucune autre.", scenes[0].get("id")))
        return found
    if not missing and all(scenes[index].get("choices") for index in _reached(links, {0})):
        found.append(_item("ending", "Aucune fin n'est atteignable depuis la première scène."))
    return found + _orphans(scenes, links)


def _reached(links: list, start: set) -> set:
    """The scenes that can be played from these ones, themselves included."""
    seen, todo = set(start), list(start)
    while todo:
        here = todo.pop()
        for leaves, _, end in links:
            if leaves == here and end is not None and end not in seen:
                seen.add(end)
                todo.append(end)
    return seen


def _orphans(scenes: list, links: list) -> list[dict]:
    """Scenes nobody can reach, one point per path to write: those that follow a lost scene come with it."""
    seen = _reached(links, {0})
    led_to = {end for start, _, end in links if start != end}
    found = []
    # A scene no choice names comes first; what is left after them only goes round in circles.
    for index in sorted(range(len(scenes)), key=lambda i: i in led_to):
        if index in seen:
            continue
        lost = _reached(links, {index}) - seen
        seen |= lost
        after = f", ni à {_count(len(lost) - 1, 'scène')} qui la {'suivent' if len(lost) > 2 else 'suit'}" if len(lost) > 1 else ""
        found.append(_item("orphan", f"On n'arrive jamais à « {scenes[index]['title']} »{after} : "
                           "il lui faut un chemin depuis une autre scène.", scenes[index].get("id")))
    return found


def _line(story: dict, scenes: list, links: list, left: list) -> str:
    if story["target"] and len(scenes) < story["target"]:
        return f"Le plan · {_count(len(scenes), 'scène')} sur {story['target']}"
    closed = sum(end is not None for _, _, end in links)
    if closed < len(links):
        return f"Le plan · {_count(closed, 'chemin')} sur {len(links)} relié{'s' if closed > 1 else ''}"
    if any(item["kind"] == "orphan" for item in left):
        return f"Le plan · {_count(len(_reached(links, {0})), 'scène')} sur {len(scenes)} accessible{'s' if len(_reached(links, {0})) > 1 else ''}"
    if left[-1]["kind"] == "size":
        return f"Le plan · {_count(len(scenes), 'scène')}, taille à choisir"
    return f"Le plan · reste {_count(len(left), 'point')}"
