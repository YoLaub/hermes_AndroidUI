"""How far a story is, and what is left before its plan is complete (SPEC-ecriture-hermes §3.9).

Everything is counted from the notebook: the agent is told what is left, it never decides that the plan is complete.
"""
from story.text import normalise

CORE = (("envie", "Qui veut quoi"), ("obstacle", "Ce qui l'empêche"),
        ("bascule", "Ce qui change"), ("fin", "La fin"))
_FIELDS = (("place", "le lieu"), ("who", "qui est là"), ("wants", "ce que chacun veut"), ("changes", "ce qui change"))


def _count(number: int, word: str) -> str:
    return f"{number} {word}{'s' if number > 1 else ''}"


def _item(kind: str, text: str, scene_id=None, to=None) -> dict:
    """`scene_id`: the scene concerned; `to`: the missing scene that paths lead to."""
    return {"kind": kind, "text": text, "scene_id": scene_id, "to": to}


def progress_of(story: dict, entries: list, scenes: list) -> dict:
    known = {normalise(e["title"]) for e in entries if e["kind"] == "core"}
    core = [{"name": name, "text": text, "known": name in known} for name, text in CORE]
    stage = "plan" if story["format"] else "format" if story["core_ready"] else "core"
    links = _links(scenes) if story["format"] == "game" else []
    if stage == "core":
        left = [_item("core", f"{point['text']}.") for point in core if not point["known"]]
        line = f"Le cœur · {_count(len(core) - len(left), 'point')} sur {len(core)}"
    elif stage == "format":
        left, line = [_item("format", "Choisir la forme de l'histoire.")], "La forme · à choisir"
    else:
        left = _left(story, scenes, links)
        line = _line(story, scenes, links, left)
    return {"stage": stage, "complete": stage == "plan" and not left, "line": line, "core": core, "scenes": len(scenes),
            "target": story["target"], "paths": len(links), "paths_closed": sum(end is not None for _, _, end in links), "left": left}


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
            text = " et ".join(filter(None, [", ".join(missing[:-1]), missing[-1]]))
            left.append(_item("fields", f"« {scene['title']} » : il manque {text}.", scene.get("id")))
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
    elif not missing and not _reaches_an_end(scenes, links):
        found.append(_item("ending", "Aucune fin n'est atteignable depuis la première scène."))
    return found


def _reaches_an_end(scenes: list, links: list) -> bool:
    seen, todo = {0}, [0]
    while todo:
        here = todo.pop()
        if not scenes[here].get("choices"):
            return True
        for start, _, end in links:
            if start == here and end is not None and end not in seen:
                seen.add(end)
                todo.append(end)
    return False


def _line(story: dict, scenes: list, links: list, left: list) -> str:
    if not left:
        return "Ton plan est complet"
    if story["target"] and len(scenes) < story["target"]:
        return f"Le plan · {_count(len(scenes), 'scène')} sur {story['target']}"
    closed = sum(end is not None for _, _, end in links)
    if closed < len(links):
        return f"Le plan · {_count(closed, 'chemin')} sur {len(links)} relié{'s' if closed > 1 else ''}"
    if left[-1]["kind"] == "size":
        return f"Le plan · {_count(len(scenes), 'scène')}, taille à choisir"
    return f"Le plan · reste {_count(len(left), 'point')}"
