"""budget.db encrypted at rest (SPEC-bank-sync §4): SQLCipher with a key read from a file on the relay volume.

Without the key the file reads as noise; a plain file is encrypted in place the first time a key is given."""
import os
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import budget_tools
from budget_crypto import encrypt_in_place, is_plain, load_key
from budget_store import BudgetStore, DatabaseError
from budget_tools import BudgetTools

KEY = "ab" * 32
SECRET_LABEL = "CB CARREFOUR MARKET RENNES"


def write_ledger(store):
    tools = BudgetTools(store)
    acc = tools.call("mario", "budget_upsert_account", {"name": "Courant", "type": "checking", "opening_balance": 0})
    tools.call("mario", "budget_add_transaction", {"account_id": acc["id"], "date": "2026-12-10", "amount": -4250,
                                                   "label": SECRET_LABEL})


def test_with_a_key_the_file_holds_no_clear_data(tmp_path):
    path = str(tmp_path / "budget.db")
    write_ledger(BudgetStore(path, key=KEY))
    raw = Path(path).read_bytes()
    assert SECRET_LABEL.encode() not in raw
    assert not raw.startswith(b"SQLite format 3\x00")
    assert BudgetStore(path, key=KEY).find_transactions()[0]["label"] == SECRET_LABEL


def test_without_the_right_key_nothing_reads(tmp_path):
    path = str(tmp_path / "budget.db")
    write_ledger(BudgetStore(path, key=KEY))
    with pytest.raises(DatabaseError):
        BudgetStore(path, key="cd" * 32)
    with pytest.raises(DatabaseError):
        BudgetStore(path)


def test_a_plain_file_is_encrypted_in_place_and_keeps_its_data(tmp_path):
    path = str(tmp_path / "budget.db")
    write_ledger(BudgetStore(path))
    assert is_plain(path)

    encrypt_in_place(path, KEY)

    assert not is_plain(path)
    assert SECRET_LABEL.encode() not in Path(path).read_bytes()
    assert BudgetStore(path, key=KEY).find_transactions()[0]["label"] == SECRET_LABEL
    assert sorted(os.listdir(tmp_path)) == ["budget.db"]  # no clear copy left behind


def test_a_missing_file_is_not_plain(tmp_path):
    assert not is_plain(str(tmp_path / "none.db"))


def test_schema_refusals_still_become_invalid_arguments(tmp_path):
    tools = BudgetTools(BudgetStore(str(tmp_path / "budget.db"), key=KEY))
    with pytest.raises(budget_tools.BudgetError) as caught:
        tools.call("mario", "budget_add_transaction", {"account_id": "nope", "date": "2026-12-10", "amount": -1,
                                                       "label": "x"})
    assert caught.value.code in ("INVALID_ARGUMENTS", "BUDGET_NOT_FOUND")


def key_file(tmp_path, content, mode=0o600):
    path = tmp_path / "budget.key"
    path.write_text(content)
    path.chmod(mode)
    return str(path)


def test_load_key_reads_64_hex_characters(tmp_path):
    assert load_key(key_file(tmp_path, KEY + "\n")) == KEY


def test_load_key_without_file_is_none(tmp_path):
    assert load_key(str(tmp_path / "absent.key")) is None


@pytest.mark.parametrize("content", ["", "short", "zz" * 32, KEY + "00"])
def test_load_key_refuses_a_malformed_key_without_showing_it(tmp_path, content):
    with pytest.raises(ValueError) as caught:
        load_key(key_file(tmp_path, content))
    assert content not in str(caught.value) or content == ""


def test_load_key_refuses_a_file_others_can_read(tmp_path):
    with pytest.raises(ValueError):
        load_key(key_file(tmp_path, KEY, mode=0o644))


def test_the_relay_store_uses_the_key_file_and_encrypts_an_old_plain_file(tmp_path, monkeypatch):
    path = str(tmp_path / "budget.db")
    write_ledger(BudgetStore(path))
    monkeypatch.setenv("BUDGET_DB_PATH", path)
    monkeypatch.setenv("BUDGET_DB_KEY_FILE", key_file(tmp_path, KEY))
    monkeypatch.setattr(budget_tools, "_instances", {})

    store = budget_tools.tools_for("app").store

    assert not is_plain(path)
    assert store.find_transactions()[0]["label"] == SECRET_LABEL
