"""One copy of the family file a day, on the same volume: against a mistake, not against losing the server."""
import os
import sqlite3
from contextlib import closing
from datetime import datetime
from pathlib import Path

KEPT = 7


def daily_backup(source: Path, *, now: datetime) -> bool:
    """True when today's copy was just made. The last seven are kept: what is deleted is gone from them after a week."""
    if not source.is_file():
        return False
    folder = source.parent / "gaston-backups"
    folder.mkdir(mode=0o700, exist_ok=True)
    target = folder / f"gaston-{now:%Y-%m-%d}.db"
    if target.exists():
        return False
    partial = folder / f"{target.name}.part"
    os.close(os.open(partial, os.O_CREAT | os.O_WRONLY | os.O_TRUNC, 0o600))
    with closing(sqlite3.connect(f"{source.resolve().as_uri()}?mode=ro", uri=True)) as origin, \
            closing(sqlite3.connect(partial)) as copy:
        origin.backup(copy)
        copy.execute("PRAGMA journal_mode=DELETE")
    os.replace(partial, target)
    for old in sorted(folder.glob("gaston-*.db"))[:-KEPT]:
        old.unlink()
    return True
