"""The Hermes gateway of the writing profile: one stateless call to POST /v1/responses."""
import json
import urllib.request
from typing import Any, Callable, Mapping

TIMEOUT_SECONDS = 120.0  # an answer takes 20 to 37 s on the real profile (SPEC-ecriture-hermes §7.3)


class AgentUnreachable(Exception):
    """No answer from the agent. Carries the kind of trouble only: an address or an error text may be private."""


def _post_json(url: str, headers: dict, body: dict, timeout: float) -> Any:
    request = urllib.request.Request(url, data=json.dumps(body).encode(), headers=headers, method="POST")
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return json.loads(response.read())


class HermesGateway:
    def __init__(self, url: str, key: str, post: Callable = _post_json):
        self._url, self._key, self._post = url.rstrip("/"), key, post

    @classmethod
    def from_environment(cls, environment: Mapping[str, str]) -> "HermesGateway":
        return cls(environment.get("STORY_HERMES_API_URL", "").strip(), environment.get("STORY_HERMES_API_KEY", "").strip())

    def __call__(self, request: dict) -> str:
        """The agent's final text."""
        if not self._url or not self._key:
            raise AgentUnreachable("not configured")
        headers = {"Authorization": f"Bearer {self._key}", "Content-Type": "application/json"}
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
