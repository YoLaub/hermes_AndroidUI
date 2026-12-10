"""Speak a reply with the active profile's own TTS settings (POST /api/tts).

The synthesis runs in a child process with the profile's HERMES_HOME and .env:
the TTS tool reads its provider, voice and key from the process environment
and config, and mutating the WebUI's process-wide environment per request
would leak one profile's key into another's run.
"""
import json
import os
import subprocess
import sys
import uuid
from pathlib import Path

from api.helpers import j

MAX_TEXT = 4000
TIMEOUT_SECONDS = 150

_CHILD = """
import json, sys
from tools.tts_tool import text_to_speech_tool
req = json.loads(sys.stdin.read())
print(text_to_speech_tool(text=req["text"], output_path=req["output_path"]))
"""


class VoiceError(RuntimeError):
    pass


def _read_env_file(path: Path) -> dict:
    values = {}
    if not path.exists():
        return values
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key, value = key.strip(), value.strip().strip('"').strip("'")
        if key and value:
            values[key] = value
    return values


def tts_subprocess_env(home: Path, base_env=None, agent_dir=None) -> dict:
    env = dict(os.environ if base_env is None else base_env)
    env["HERMES_HOME"] = str(home)
    env.update(_read_env_file(Path(home) / ".env"))
    if agent_dir:
        existing = env.get("PYTHONPATH", "")
        env["PYTHONPATH"] = os.pathsep.join(p for p in (str(agent_dir), existing) if p)
    return env


def _agent_dir():
    try:
        from api.config import _AGENT_DIR
        return _AGENT_DIR
    except Exception:
        return None


def synthesize(home: Path, text: str, run=subprocess.run) -> str:
    """Return the path of the audio file spoken by the profile at [home]."""
    text = (text or "").strip()
    if not text:
        raise ValueError("text is required")
    home = Path(home)
    output = home / "audio_cache" / f"webui_tts_{uuid.uuid4().hex}.mp3"
    output.parent.mkdir(parents=True, exist_ok=True)
    try:
        done = run(
            [sys.executable, "-c", _CHILD],
            input=json.dumps({"text": text[:MAX_TEXT], "output_path": str(output)}),
            capture_output=True,
            text=True,
            env=tts_subprocess_env(home, agent_dir=_agent_dir()),
            timeout=TIMEOUT_SECONDS,
        )
    except subprocess.TimeoutExpired:
        raise VoiceError(f"speech synthesis timed out after {TIMEOUT_SECONDS}s") from None
    if done.returncode != 0:
        raise VoiceError(f"speech synthesis failed: {(done.stderr or '').strip()[-500:]}")
    result = None
    for line in reversed((done.stdout or "").strip().splitlines()):
        try:
            result = json.loads(line)
            break
        except ValueError:
            continue
    if not isinstance(result, dict):
        raise VoiceError("speech synthesis returned no result")
    if not result.get("success"):
        raise VoiceError(str(result.get("error") or "speech synthesis failed"))
    return str(result.get("file_path") or output)


def _request_home() -> Path:
    from api.profiles import get_active_hermes_home
    return Path(get_active_hermes_home())


def handle_tts(handler, body):
    """POST /api/tts {"text": "..."} -> {"path": "<audio file for /api/media>"}."""
    text = str((body or {}).get("text") or "").strip()
    if not text:
        return j(handler, {"error": "text is required"}, status=400)
    try:
        return j(handler, {"path": synthesize(_request_home(), text)})
    except VoiceError as e:
        return j(handler, {"error": str(e)}, status=502)
