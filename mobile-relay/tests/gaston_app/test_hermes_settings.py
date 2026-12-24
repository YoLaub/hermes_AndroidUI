"""Where the relay finds Gaston's profile on the shared gateway."""
import json

from gaston import probe
from gaston.reasoning.hermes import HermesSettings


def test_without_a_key_gaston_is_off(tmp_path):
    settings = HermesSettings.from_environment({"GASTON_SECRETS_DIR": str(tmp_path)})
    assert not settings.enabled


def test_the_key_file_is_enough(tmp_path):
    (tmp_path / "gaston_hermes.key").write_text("from-file\n")
    settings = HermesSettings.from_environment({"GASTON_SECRETS_DIR": str(tmp_path)})
    assert settings.enabled
    assert settings.api_key == "from-file"
    assert settings.base_url == "http://hermes-agent:8642/p/intendant"


def test_the_environment_wins_over_the_file(tmp_path):
    (tmp_path / "gaston_hermes.key").write_text("from-file")
    settings = HermesSettings.from_environment(
        {"GASTON_SECRETS_DIR": str(tmp_path), "GASTON_HERMES_API_KEY": "k", "GASTON_HERMES_API_URL": "http://other:1/"})
    assert (settings.api_key, settings.base_url) == ("k", "http://other:1")


def _answer(text):
    return {"status": "completed", "output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}


def test_the_probe_passes_only_when_the_marker_is_read(capsys):
    settings = HermesSettings(base_url="http://h", api_key="very-secret")
    sent = []

    def reads(url, headers, body, timeout):
        sent.append((url, body))
        return _answer("The text is GASTON-ABC123.")

    assert probe.run(settings, post=reads, marker="GASTON-ABC123") == 0
    assert sent[0][0] == "http://h/v1/responses"
    assert sent[0][1]["store"] is False
    assert "GASTON-ABC123" not in json.dumps(sent[0][1])  # only drawn in the picture
    assert probe.run(settings, post=lambda *a: _answer("no idea"), marker="GASTON-ABC123") == 1


def test_the_probe_names_the_trouble_without_the_key(tmp_path, capsys):
    def refused(*_):
        raise OSError("http://h very-secret")

    assert probe.run(HermesSettings(base_url="http://h", api_key="very-secret"), post=refused) == 1
    assert probe.run(HermesSettings(base_url="http://h", api_key=None)) == 2
    printed = capsys.readouterr().out
    assert "OSError" in printed and "very-secret" not in printed
