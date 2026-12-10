"""POST /api/tts: speak a reply with the active profile's own TTS settings.

The app's voice mode sends the text of each finished reply here. The synthesis
runs in a child process with the profile's HERMES_HOME and .env, so one
profile's voice key never leaks into the WebUI process or another profile.
"""
import json
import subprocess
from pathlib import Path

import api.voice as voice
import pytest


@pytest.fixture
def home(tmp_path):
    h = tmp_path / "profiles" / "john"
    h.mkdir(parents=True)
    (h / ".env").write_text("VOICE_TOOLS_OPENAI_KEY=fish-key\n# comment\nEMPTY=\n")
    return h


def _completed(stdout, code=0, stderr=""):
    return subprocess.CompletedProcess(args=[], returncode=code, stdout=stdout, stderr=stderr)


def test_the_child_gets_the_profile_home_and_its_env(home):
    env = voice.tts_subprocess_env(home, base_env={"PATH": "/bin", "HERMES_HOME": "/root-home"}, agent_dir="/agent")
    assert env["HERMES_HOME"] == str(home)
    assert env["VOICE_TOOLS_OPENAI_KEY"] == "fish-key"
    assert "EMPTY" not in env
    assert env["PATH"] == "/bin"
    assert env["PYTHONPATH"].split(":")[0] == "/agent"


def test_synthesis_writes_into_the_profile_audio_cache(home):
    seen = {}

    def run(cmd, **kw):
        seen.update(kw)
        out = Path(json.loads(kw["input"])["output_path"])
        return _completed("log line\n" + json.dumps({"success": True, "file_path": str(out)}) + "\n")

    path = voice.synthesize(home, "Bonjour Yoann", run=run)
    assert Path(path).parent == home / "audio_cache"
    assert path.endswith(".mp3")
    assert json.loads(seen["input"])["text"] == "Bonjour Yoann"
    assert seen["env"]["HERMES_HOME"] == str(home)
    assert seen["timeout"] > 0


def test_long_text_is_cut_to_the_provider_limit(home):
    sent = {}

    def run(cmd, **kw):
        sent["text"] = json.loads(kw["input"])["text"]
        return _completed(json.dumps({"success": True, "file_path": "/x.mp3"}))

    voice.synthesize(home, "a" * 10_000, run=run)
    assert len(sent["text"]) == voice.MAX_TEXT


def test_a_tool_error_is_reported(home):
    def run(cmd, **kw):
        return _completed(json.dumps({"success": False, "error": "402 no credit"}))

    with pytest.raises(voice.VoiceError, match="402 no credit"):
        voice.synthesize(home, "x", run=run)


def test_a_crashed_child_is_reported(home):
    def run(cmd, **kw):
        return _completed("", code=1, stderr="Traceback ... ImportError")

    with pytest.raises(voice.VoiceError, match="ImportError"):
        voice.synthesize(home, "x", run=run)


def test_a_timeout_is_reported(home):
    def run(cmd, **kw):
        raise subprocess.TimeoutExpired(cmd, kw["timeout"])

    with pytest.raises(voice.VoiceError, match="timed out"):
        voice.synthesize(home, "x", run=run)


def test_empty_text_is_refused(home):
    with pytest.raises(ValueError):
        voice.synthesize(home, "   ", run=lambda *a, **k: None)


@pytest.fixture
def replies(monkeypatch, home):
    monkeypatch.setattr(voice, "j", lambda handler, data, status=200: (status, data))
    monkeypatch.setattr(voice, "_request_home", lambda: home)
    return home


def test_the_route_speaks_with_the_request_profile(monkeypatch, replies):
    asked = {}

    def synth(home, text):
        asked["home"], asked["text"] = home, text
        return str(home / "audio_cache" / "a.mp3")

    monkeypatch.setattr(voice, "synthesize", synth)
    status, data = voice.handle_tts(None, {"text": "Salut"})
    assert status == 200
    assert data == {"path": str(replies / "audio_cache" / "a.mp3")}
    assert asked == {"home": replies, "text": "Salut"}


def test_the_route_refuses_empty_text(replies):
    status, data = voice.handle_tts(None, {"text": "  "})
    assert status == 400


def test_the_route_reports_a_provider_failure(monkeypatch, replies):
    def synth(home, text):
        raise voice.VoiceError("402 no credit")

    monkeypatch.setattr(voice, "synthesize", synth)
    status, data = voice.handle_tts(None, {"text": "x"})
    assert status == 502
    assert "402 no credit" in data["error"]
