"""The picture of a dish: an SVG written by the model, so untrusted.

It is parsed, checked against a short list of shapes and attributes, then written again from what was understood. No text,
link, script, style, reference, entity or animation can get through; anything unexpected refuses the whole drawing.
"""
import hashlib
import re
import xml.etree.ElementTree as ElementTree

_MAX_SOURCE, _MAX_ELEMENTS, _MAX_DEPTH = 20_000, 150, 6
_NAMESPACE = "http://www.w3.org/2000/svg"
_NUMBER = re.compile(r"-?(?:\d{1,4}(?:\.\d{1,6})?|\.\d{1,6})")
_COLOR = re.compile(r"none|#[0-9a-fA-F]{3}|#[0-9a-fA-F]{6}")
_PATH = re.compile(r"[Mm][MmLlHhVvCcSsQqTtAaZz0-9\s,.\-]{1,3000}")
_POINTS = re.compile(r"[0-9\s,.\-]{3,2000}")
_TRANSFORM = re.compile(r"(?:(?:translate|rotate|scale)\([0-9\s,.\-]{1,40}\)\s*){1,3}")
_PAINT = {
    "fill": _COLOR, "stroke": _COLOR, "stroke-width": _NUMBER, "opacity": _NUMBER, "fill-opacity": _NUMBER,
    "stroke-opacity": _NUMBER, "stroke-linecap": re.compile("butt|round|square"),
    "stroke-linejoin": re.compile("miter|round|bevel"), "fill-rule": re.compile("nonzero|evenodd"), "transform": _TRANSFORM,
}
_SHAPES = {
    "g": {},
    "path": {"d": _PATH},
    "circle": dict.fromkeys(("cx", "cy", "r"), _NUMBER),
    "ellipse": dict.fromkeys(("cx", "cy", "rx", "ry"), _NUMBER),
    "rect": dict.fromkeys(("x", "y", "width", "height", "rx", "ry"), _NUMBER),
    "line": dict.fromkeys(("x1", "y1", "x2", "y2"), _NUMBER),
    "polyline": {"points": _POINTS},
    "polygon": {"points": _POINTS},
}


class DrawingRejected(ValueError):
    """The answer holds no drawing made only of the allowed shapes."""


def drawing_id(dish_name: str) -> str:
    """One drawing per dish name, whatever its case and spacing. The name itself never appears in a URL or a log."""
    return hashlib.sha256(" ".join(dish_name.split()).casefold().encode()).hexdigest()[:32]


def clean_drawing(answer: str) -> str:
    start, end = answer.find("<svg"), answer.rfind("</svg>")
    if start < 0 or end < start:
        raise DrawingRejected("no svg")
    source = answer[start:end + len("</svg>")]
    # Without "<!" there is no document type, hence no entity to expand; "&" would only serve to hide something.
    if len(source) > _MAX_SOURCE or any(mark in source for mark in ("<!", "<?", "&")):
        raise DrawingRejected("oversized or not plain markup")
    try:
        root = ElementTree.fromstring(source)
    except ElementTree.ParseError as error:
        raise DrawingRejected("malformed") from error
    if _tag(root) != "svg" or (root.get("viewBox") or "").split() != ["0", "0", "100", "100"]:
        raise DrawingRejected("unexpected root")
    count = sum(1 for _ in root.iter()) - 1
    if not 1 <= count <= _MAX_ELEMENTS:
        raise DrawingRejected("empty or too many shapes")
    body = "".join(_written(child, depth=1) for child in root)
    return f'<svg xmlns="{_NAMESPACE}" viewBox="0 0 100 100">{body}</svg>'


def _tag(element: ElementTree.Element) -> str:
    return element.tag.removeprefix(f"{{{_NAMESPACE}}}")


def _written(element: ElementTree.Element, *, depth: int) -> str:
    tag = _tag(element)
    if tag not in _SHAPES or depth > _MAX_DEPTH or (element.text or "").strip() or (element.tail or "").strip():
        raise DrawingRejected("unexpected element")
    allowed = _PAINT | _SHAPES[tag]
    attributes = ""
    for name, value in element.attrib.items():
        if name not in allowed or not allowed[name].fullmatch(value.strip()):
            raise DrawingRejected("unexpected attribute")
        attributes += f' {name}="{" ".join(value.split())}"'
    children = "".join(_written(child, depth=depth + 1) for child in element)
    if len(element) and tag != "g":
        raise DrawingRejected("unexpected nesting")
    return f"<{tag}{attributes}>{children}</{tag}>" if tag == "g" else f"<{tag}{attributes}/>"
