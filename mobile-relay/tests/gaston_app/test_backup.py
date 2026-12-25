"""One copy of the family file a day, seven kept, next to it."""
import sqlite3
import stat
from datetime import datetime, timedelta, timezone

from gaston.services.backup import daily_backup

NOW = datetime(2026, 12, 25, 3, 0, tzinfo=timezone.utc)


def _family_file(tmp_path):
    path = tmp_path / "gaston.db"
    with sqlite3.connect(path) as connection:
        connection.execute("PRAGMA journal_mode=WAL")
        connection.execute("CREATE TABLE recipe (name TEXT)")
        connection.execute("INSERT INTO recipe VALUES ('Gnocchi')")
    return path


def test_a_copy_can_be_read_and_is_private(tmp_path):
    path = _family_file(tmp_path)
    assert daily_backup(path, now=NOW)
    copy = tmp_path / "gaston-backups" / "gaston-2026-12-25.db"
    assert sqlite3.connect(copy).execute("SELECT name FROM recipe").fetchall() == [("Gnocchi",)]
    assert stat.S_IMODE(copy.stat().st_mode) == 0o600
    assert stat.S_IMODE(copy.parent.stat().st_mode) == 0o700


def test_once_a_day_and_seven_kept(tmp_path):
    path = _family_file(tmp_path)
    for day in range(9):
        assert daily_backup(path, now=NOW + timedelta(days=day))
        assert not daily_backup(path, now=NOW + timedelta(days=day, hours=1))
    kept = sorted(file.name for file in (tmp_path / "gaston-backups").iterdir())
    assert len(kept) == 7
    assert kept[0] == "gaston-2026-12-27.db"


def test_no_family_file_yet_makes_no_empty_copy(tmp_path):
    assert not daily_backup(tmp_path / "gaston.db", now=NOW)
    assert list(tmp_path.iterdir()) == []


def test_the_hourly_purge_makes_the_copy(tmp_path, monkeypatch):
    import gaston.relay
    monkeypatch.setenv("GASTON_DB_PATH", str(_family_file(tmp_path)))
    gaston.relay.purge()
    assert len(list((tmp_path / "gaston-backups").iterdir())) == 1
