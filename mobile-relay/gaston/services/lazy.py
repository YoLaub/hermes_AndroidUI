"""Stores opened on first use, on the file named by GASTON_DB_PATH (read at call time, one instance per path).

The relay also serves mobile control, Budget and TDAH: importing this package must not touch the disk, so a missing or
broken family file can only fail a family request.
"""
import os
import threading
from collections.abc import Callable

DEFAULT_DB_PATH = "/data/gaston.db"
_guard = threading.Lock()


def database_path() -> str:
    return os.environ.get("GASTON_DB_PATH", DEFAULT_DB_PATH)


class LazyStore:
    """Stands for the store [factory] opens; reading or replacing an attribute reaches the real one."""

    def __init__(self, factory: Callable[[str], object]) -> None:
        object.__setattr__(self, "_factory", factory)
        object.__setattr__(self, "_opened", {})

    def _store(self) -> object:
        path = database_path()
        with _guard:
            if path not in self._opened:
                self._opened[path] = self._factory(path)
            return self._opened[path]

    def __getattr__(self, name: str) -> object:
        return getattr(self._store(), name)

    def __setattr__(self, name: str, value: object) -> None:
        setattr(self._store(), name, value)

    def __delattr__(self, name: str) -> None:
        vars(self._store()).pop(name, None)
