"""The Hermes gateway of the writing profile: one stateless call to POST /v1/responses."""
import json
import os
import urllib.request
from typing import Any, Callable, Mapping

DEFAULT_URL = "http://hermes-agent:8642/p/ecrivain"  # the shared gateway, on the private network of the stack
KEY_FILE = "story_hermes.key"
TIMEOUT_SECONDS = 120.0  # an answer takes 20 to 37 s on the real profile (SPEC-ecriture-hermes §7.3)


class AgentUnreachable(Exception):
    """No answer from the agent. Carries the kind of trouble only: an address or an error text may be private."""


def _post_json(url: str, headers: dict, body: dict, timeout: float) -> Any:
    request = urllib.request.Request(url, data=json.dumps(body).encode(), headers=headers, method="POST")
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return json.loads(response.read())


class HermesGateway:
    def __init__(self, url: str, key: str, post: Callable = _post_json, key_file: str = ""):
        self._url, self._key, self._post, self._key_file = url.rstrip("/"), key, post, key_file

    @classmethod
    def from_environment(cls, environment: Mapping[str, str]) -> "HermesGateway":
        """The key comes from the environment, or from the folder that already holds the relay's other secrets."""
        folder = environment.get("STORY_SECRETS_DIR", "").strip() or "/data/secrets"
        return cls(environment.get("STORY_HERMES_API_URL", "").strip() or DEFAULT_URL,
                   environment.get("STORY_HERMES_API_KEY", "").strip(), key_file=os.path.join(folder, KEY_FILE))

    def _read_key(self) -> str:
        """Read at each call: a replaced key works without a restart."""
        if self._key or not self._key_file:
            return self._key
        try:
            with open(self._key_file, encoding="utf-8") as file:
                return file.read().strip()
        except (OSError, ValueError):
            return ""

    def __call__(self, request: dict) -> str:
        """The agent's final text."""
        key = self._read_key()
        if not self._url or not key:
            raise AgentUnreachable("not configured")
        headers = {"Authorization": f"Bearer {key}", "Content-Type": "application/json"}
        try:
            payload = self._post(f"{self._url}/v1/responses", headers, request, TIMEOUT_SECONDS)
        except (OSError, ValueError) as error:  # URLError, HTTPError and timeouts are OSError
            raise AgentUnreachable(type(error).__name__) from None
        # A failed run still carries a text, the error's: only the status tells it from an answer.
        if not isinstance(payload, dict) or payload.get("status") != "completed":
            raise AgentUnreachable("run not completed")
        texts = [part["text"] for item in payload.get("output") or [] if item.get("type") == "message"
                 for part in item.get("content") or [] if part.get("type") == "output_text" and part.get("text")]
        if not texts:
            raise AgentUnreachable("no text")
        return texts[-1]
