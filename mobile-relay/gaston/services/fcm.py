import json
import logging
from collections.abc import Mapping
from dataclasses import dataclass, field

import requests

logger = logging.getLogger("gaston.fcm")

_FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
_FCM_SEND_URL = "https://fcm.googleapis.com/v1/projects/{project_id}/messages:send"
# FCM error codes that mean the token is gone for good and should be pruned.
_DEAD_TOKEN_CODES = frozenset({"UNREGISTERED", "NOT_FOUND", "INVALID_ARGUMENT"})


@dataclass(frozen=True)
class FcmSettings:
    service_account_info: Mapping[str, object] | None
    project_id: str | None

    @property
    def enabled(self) -> bool:
        return self.service_account_info is not None and self.project_id is not None

    @classmethod
    def from_environment(cls, environment: Mapping[str, str]) -> "FcmSettings":
        raw = environment.get("GASTON_FCM_SERVICE_ACCOUNT_JSON", "").strip()
        info: Mapping[str, object] | None = None
        if raw:
            try:
                parsed = json.loads(raw)
                if isinstance(parsed, dict):
                    info = parsed
                else:
                    logger.error("GASTON_FCM_SERVICE_ACCOUNT_JSON is not a JSON object; push disabled")
            except json.JSONDecodeError:
                logger.error("GASTON_FCM_SERVICE_ACCOUNT_JSON is not valid JSON; push disabled")
        project_id = environment.get("GASTON_FCM_PROJECT_ID", "").strip() or None
        if project_id is None and info is not None:
            candidate = info.get("project_id")
            project_id = candidate if isinstance(candidate, str) and candidate else None
        return cls(service_account_info=info, project_id=project_id)


@dataclass
class SendResult:
    """What happened when a data message was fanned out to the parent devices."""

    delivered: int = 0
    disabled: bool = False
    auth_failed: bool = False
    dead_tokens: list[str] = field(default_factory=list)
    failures: list[str] = field(default_factory=list)  # human-readable, one per failed token

    def summary(self) -> str:
        if self.disabled:
            return "push disabled (no FCM service account configured)"
        if self.auth_failed:
            return "push skipped: could not obtain an FCM access token"
        parts = [f"delivered to {self.delivered} device(s)"]
        if self.dead_tokens:
            parts.append(f"{len(self.dead_tokens)} stale token(s) to prune")
        if self.failures:
            parts.append(f"{len(self.failures)} transient failure(s): {'; '.join(self.failures)}")
        return ", ".join(parts)


class FcmSender:
    """Sends FCM HTTP v1 data messages. A failed send never propagates to the caller."""

    def __init__(self, settings: FcmSettings) -> None:
        self._settings = settings

    def send_data_message(self, tokens: list[str], data: dict[str, str]) -> SendResult:
        if not self._settings.enabled:
            return SendResult(disabled=True)
        if not tokens:
            return SendResult(delivered=0)
        try:
            access_token = self._access_token()
        except Exception:  # noqa: BLE001 - a broken credential must not break the request
            logger.exception("Could not obtain an FCM access token; push skipped")
            return SendResult(auth_failed=True)

        url = _FCM_SEND_URL.format(project_id=self._settings.project_id)
        headers = {"Authorization": f"Bearer {access_token}", "Content-Type": "application/json"}
        result = SendResult()
        for token in tokens:
            body = {"message": {"token": token, "data": data}}
            try:
                response = requests.post(url, headers=headers, json=body, timeout=10)
            except requests.RequestException as error:
                result.failures.append(f"{type(error).__name__}")
                continue
            if response.status_code < 300:
                result.delivered += 1
                continue
            code = _error_code(response)
            if response.status_code == 404 or code in _DEAD_TOKEN_CODES:
                result.dead_tokens.append(token)
            else:
                result.failures.append(f"HTTP {response.status_code} {code or ''}".strip())
        return result

    def _access_token(self) -> str:
        from google.auth.transport.requests import Request
        from google.oauth2 import service_account

        credentials = service_account.Credentials.from_service_account_info(
            dict(self._settings.service_account_info or {}),
            scopes=[_FCM_SCOPE],
        )
        credentials.refresh(Request())
        return str(credentials.token)


def _error_code(response: "requests.Response") -> str | None:
    try:
        payload = response.json()
    except ValueError:
        return None
    error = payload.get("error", {}) if isinstance(payload, dict) else {}
    for detail in error.get("details", []):
        code = detail.get("errorCode")
        if isinstance(code, str):
            return code
    status = error.get("status")
    return status if isinstance(status, str) else None
