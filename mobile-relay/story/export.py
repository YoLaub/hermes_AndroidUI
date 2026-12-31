"""A story taken out of the app: a document to read, and the files of the tool it will be developed with (§3.8).

Scenes are linked by id: the ids stay the same from one export to the next, titles may change.
"""
import base64
import io
import json
import re
import unicodedata
import uuid
import zipfile
from pathlib import Path

from story.details import DETAILS
from story.sheets import BOXES, SHEET_KINDS, sheets_of
from story.text import normalise

SUPPORTS = ("unity", "godot", "web", "twine", "document")
UNITY_CODE = (Path(__file__).parent / "export_unity.cs").read_text(encoding="utf-8")
_SHEETS = {"rules": "Règles du jeu", "place": "Fiches des lieux", "character": "Fiches des personnages",
           "enemy": "Fiches des ennemis", "boss": "Fiches des boss"}
_BOX_NAMES = list(dict.fromkeys(name for boxes in BOXES.values() for name in boxes))
_KINDS = (("core", "Le cœur"), ("character", "Personnages"), ("place", "Lieux"), ("rule", "Règles"),
          ("decision", "Décisions"), ("gap", "À trouver"))
_FORMATS = {"short_story": "Nouvelle", "novel": "Roman", "film": "Film", "series": "Série", "game": "Jeu"}
_DATA = "story.json contient tout : elements (personnages, lieux, règles, décisions), scenes, sheets (les fiches : lieux, personnages, et pour un jeu règles, ennemis et boss ; kind dit laquelle), et start, l'id de la première scène.\n" \
        "Un choix mène à la scène dont l'id est toId ; toId vide veut dire que la scène reste à écrire (son titre est dans toTitle).\n" \
        "Une scène dit son lieu et ses personnages par l'id de leurs fiches : placeSheet et whoSheets. Vide : pas de fiche.\n"
_README = {
    "unity": "Copie le dossier Assets dans celui de ton projet Unity (il ajoute Assets/Atelier).\n"
             "Dans un script : Atelier.Story story = Atelier.Story.Load(); puis story.First et story.Next(choix).\n"
             "Chaque scène dit aussi ce qui se passe avant, ce qui la déclenche, ce qui change, son ambiance, son décor, ses tenues, ses objets, ses armes et ses sons, si tu les as décrits.\n"
             "Après un nouvel export, remplace tout le dossier Assets/Atelier.\n\n" + _DATA,
    "godot": "Copie story.json dans ton projet, puis lis-le :\n"
             'var story = JSON.parse_string(FileAccess.get_file_as_string("res://story.json"))\n\n' + _DATA,
    "web": "story.json se lit directement en JavaScript, Kotlin ou tout autre langage.\n\n" + _DATA,
    "twine": "Dans Twine : Bibliothèque, Importer, puis choisis story.twee.\n",
    "document": "",
}


def export(book: dict, support: str) -> dict:
    """The name of a zip file, and its content in base64."""
    slug = _slug(book["story"]["title"])
    files = {f"{slug}.md": _document(book)}
    if support == "unity":
        files |= {"Assets/Atelier/Resources/story.json": _data(book), "Assets/Atelier/Story.cs": UNITY_CODE}
    elif support == "twine":
        files["story.twee"] = _twee(book)
    elif support != "document":
        files["story.json"] = _data(book)
    files["LISEZ-MOI.txt"] = f"Export d'Atelier.\n\n{slug}.md : toute l'histoire, à lire.\n\n{_README[support]}"
    content = io.BytesIO()
    with zipfile.ZipFile(content, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, text in files.items():
            archive.writestr(name, text)
    return {"name": f"{slug}-{support}.zip", "data": base64.b64encode(content.getvalue()).decode()}


def _slug(title: str) -> str:
    plain = unicodedata.normalize("NFKD", title).encode("ascii", "ignore").decode().lower()
    return re.sub(r"[^a-z0-9]+", "-", plain).strip("-")[:50].strip("-") or "histoire"


def _by_title(scenes: list) -> dict:
    return {normalise(scene["title"]): scene for scene in reversed(scenes)}


def _data(book: dict) -> str:
    """No null and no map: Unity's JsonUtility reads neither."""
    story, scenes, named = book["story"], book["scenes"], _by_title(book["scenes"])
    texts = ("id", "title", "summary", "place", "wants", "changes", "sequence", "notes", *DETAILS)
    return json.dumps({
        "version": 2, "title": story["title"], "pitch": story["pitch"], "format": story["format"] or "",
        "start": scenes[0]["id"] if scenes else "", "complete": book["progress"]["complete"],
        "elements": [{"kind": e["kind"], "title": e["title"], "content": e["content"], "certain": e["certainty"] == "sure",
                      "fromAgent": e["origin"] != "person"} for e in book["entries"]],
        "scenes": [{**{name: scene[name] or "" for name in texts}, "who": scene["who"], "act": scene["act"] or 0,
                    "placeSheet": next((s["id"] for s in sheets_of(scene, book["sheets"], "place")), ""),
                    "whoSheets": [s["id"] for s in sheets_of(scene, book["sheets"], "character")],
                    "isEnding": not scene["choices"],
                    "choices": [{"label": c["label"], "toId": named.get(normalise(c["to"]), {}).get("id", ""), "toTitle": c["to"]}
                                for c in scene["choices"]]} for scene in scenes],
        "sheets": [{**{k: s[k] for k in ("id", "kind", "title", "names")}, **{name: s["boxes"].get(name, "") for name in _BOX_NAMES}}
                   for s in book["sheets"]],
        "left": [item["text"] for item in book["progress"]["left"]],
    }, ensure_ascii=False, indent=2)


def _document(book: dict) -> str:
    story, named = book["story"], _by_title(book["scenes"])
    lines = [f"# {story['title']}", "", f"{_FORMATS.get(story['format'], 'Format à trouver')} · {book['progress']['line']}", ""]
    if story["pitch"]:
        lines += [story["pitch"], ""]
    if book["progress"]["left"]:
        lines += ["## Ce qui reste à faire", "", *[f"- {item['text']}" for item in book["progress"]["left"]], ""]
    if book["progress"]["to_describe"]:
        lines += ["## Scènes à décrire", "", *[f"- {item['text']}" for item in book["progress"]["to_describe"]], ""]
    if book["progress"]["sheets_left"]:
        lines += ["## Fiches à faire", "", *[f"- {item['text']}" for item in book["progress"]["sheets_left"]], ""]
    for kind, name in _KINDS:
        entries = [e for e in book["entries"] if e["kind"] == kind]
        if entries:
            lines += [f"## {name}", ""]
            lines += [f"- {'**' + e['title'] + '** : ' if e['title'] else ''}{e['content']}{'' if e['certainty'] == 'sure' else ' (à confirmer)'}"
                      for e in entries] + [""]
    numbers = {scene["id"]: str(n) for n, scene in enumerate(book["scenes"], 1)}
    for kind in SHEET_KINDS:
        sheets = [s for s in book["sheets"] if s["kind"] == kind]
        lines += [f"## {_SHEETS[kind]}", ""] if sheets else []
        for sheet in sheets:
            facts = [(label, sheet["boxes"].get(box)) for box, label in BOXES[kind].items()]
            facts += [("Autres noms", ", ".join(sheet["names"])), ("Scènes", ", ".join(numbers[i] for i in sheet["scenes"]))]
            heading = [] if kind == "rules" else [f"### {sheet['title']}", ""]
            lines += [*heading, *[f"- {label} : {value}" for label, value in facts if value], ""]
    if book["scenes"]:
        lines += ["## Le plan", ""]
    for number, scene in enumerate(book["scenes"], 1):
        lines += [f"### {number}. {scene['title']}", ""]
        where = " · ".join(filter(None, [f"Acte {scene['act']}" if scene["act"] else "", scene["sequence"] or ""]))
        lines += [text + "\n" for text in (where, scene["summary"]) if text]
        facts = (("Lieu", _with_sheets(scene["place"], scene, book, "place")),
                 ("Qui est là", _with_sheets(", ".join(scene["who"]), scene, book, "character")), ("Ce que chacun veut", scene["wants"]),
                 ("Ce qui change", scene["changes"]), *((label, scene[name]) for name, label in DETAILS.items()), ("Notes", scene["notes"]))
        lines += [f"- {name} : {value}" for name, value in facts if value]
        if scene["choices"]:
            lines += ["", "Choix :", ""]
            lines += [f"- {c['label']} → **{c['to']}**{'' if normalise(c['to']) in named else ' (scène à écrire)'}" for c in scene["choices"]]
        elif story["format"] == "game":
            lines += ["", "Fin de l'histoire."]
        lines.append("")
    if book["ideas"]:
        lines += ["## Les idées de départ", "", *[f"- {idea['text']}" for idea in book["ideas"]], ""]
    return "\n".join(lines)


def _with_sheets(text: str, scene: dict, book: dict, kind: str) -> str:
    titles = [f"« {s['title']} »" for s in sheets_of(scene, book["sheets"], kind)]
    return f"{text} ({'fiches' if len(titles) > 1 else 'fiche'} {', '.join(titles)})" if titles else text


def _plain(text: str) -> str:
    """Without the signs that Twine reads as links or passage tags."""
    return " ".join(re.sub(r"->|<-|[\[\]{}|<>\\]", " ", text).split()) or "Sans titre"


def _twee(book: dict) -> str:
    names, taken = {}, {"StoryTitle", "StoryData"}
    for scene in book["scenes"]:
        name, number = _plain(scene["title"]), 2
        while name in taken:
            name, number = f"{_plain(scene['title'])} ({number})", number + 1
        taken.add(name)
        names[scene["id"]] = name
    named = _by_title(book["scenes"])
    head = {"ifid": str(uuid.UUID(book["story"]["id"])).upper(), **({"start": names[book["scenes"][0]["id"]]} if book["scenes"] else {})}
    parts = [f":: StoryTitle\n{_body(book['story']['title'])}", f":: StoryData\n{json.dumps(head, ensure_ascii=False, indent=2)}"]
    for scene in book["scenes"]:
        links = []
        for choice in scene["choices"]:
            target = named.get(normalise(choice["to"]))
            links.append(f"[[{_plain(choice['label'])}->{names[target['id']] if target else _plain(choice['to'])}]]")
        texts = (scene["place"], scene["summary"], scene["wants"], scene["changes"])
        parts.append(f":: {names[scene['id']]}\n" + "\n\n".join([*[_body(text) for text in texts if text], *links]))
    return "\n\n\n".join(parts) + "\n"


def _body(text: str) -> str:
    return re.sub(r"(?m)^::", " ::", text)
