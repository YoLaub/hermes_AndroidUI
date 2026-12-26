"""Comparing words whatever their case, apostrophes and punctuation."""
import re
import unicodedata


def normalise(text: str) -> str:
    text = unicodedata.normalize("NFKC", text).lower().replace("’", "'")
    return re.sub(r"[^\w']+", " ", text).strip()
