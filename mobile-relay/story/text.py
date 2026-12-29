"""Comparing words whatever their case, apostrophes and punctuation."""
import re
import unicodedata


def normalise(text: str) -> str:
    text = unicodedata.normalize("NFKC", text).lower().replace("’", "'")
    return re.sub(r"[^\w']+", " ", text).strip()


def words_of(text: str) -> set[str]:
    """What a text speaks of, to compare it with another: no accent, no plural, no small word."""
    bare = "".join(c for c in unicodedata.normalize("NFD", normalise(text)) if not unicodedata.combining(c))
    return {word.rstrip("sx") for word in re.split(r"[^\w]+", bare) if len(word) > 3}
