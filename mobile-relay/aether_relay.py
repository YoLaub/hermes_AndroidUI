"""Device-scoped AETHER command lifetimes, independent of HTTP and Android sessions."""

import asyncio
import json
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Callable
from uuid import uuid4

from aether_mail import MailCommand
from aether_observation import decode_observation
from aether_protocol import DesktopOpen, Gesture, Move, ObserveScreen, envelope


@dataclass(eq=False)
class Connection:
    device_id: str
    socket: object
    profile: str | None = None
    session_id: str = field(default_factory=lambda: uuid4().hex)
    status: dict | None = None
    seen: float = field(default_factory=time.monotonic)
    pending: tuple | None = None
    can_move: bool = True
    can_gesture: bool = False
    can_open: bool = False
    can_observe: bool = False
    can_mail: bool = False
    authorized: Callable[[], bool] = lambda: True


class AetherRelay:
    def __init__(self):
        self.connections = {}

    async def connect(self, device_id, socket, can_move=True, authorized=lambda: True, profile=None):
        old = self.connections.get(device_id)
        if old:
            self.disconnect(old)
        connection = Connection(device_id, socket, profile=profile, can_move=can_move, authorized=authorized)
        self.connections[device_id] = connection
        if old:
            try:
                await asyncio.wait_for(old.socket.close(code=1000), 1)
            except Exception:
                pass  # Replaced sessions cannot retain command authority if close fails.
        return connection

    def disconnect(self, connection):
        if self.connections.get(connection.device_id) is connection:
            self.connections.pop(connection.device_id)
        if connection.pending:
            cid, future, args = connection.pending
            if not future.done():
                future.set_result(self.error(cid, "session_lost"))

    def owned(self, profile, device_id):
        """A profile reaches only the avatars it owns; an ownerless avatar is reachable by nobody."""
        connection = self.connections.get(device_id)
        if connection and connection.profile is not None and connection.profile == profile:
            return connection
        return None

    def status(self, profile):
        return {
            "devices": [
                {
                    "device_id": c.device_id,
                    "connected": True,
                    "status": c.status if time.monotonic() - c.seen < 40 else None,
                }
                for c in self.connections.values()
                if self.owned(profile, c.device_id)
            ]
        }

    @staticmethod
    def error(cid, code):
        return {"command_id": cid, "status": "failed", "error": {"code": code, "retryable": False}}

    async def move(self, profile, arguments):
        return await self._command(profile, Move.model_validate(arguments))

    async def gesture(self, profile, arguments):
        return await self._command(profile, Gesture.model_validate(arguments))

    async def open_desktop(self, profile, arguments):
        return await self._command(profile, DesktopOpen.model_validate(arguments))

    async def mail(self, profile, arguments):
        return await self._command(profile, MailCommand.model_validate(arguments))

    async def observe(self, profile, arguments):
        return await self._command(profile, ObserveScreen.model_validate(arguments))

    async def _command(self, profile, args):
        mail = isinstance(args, MailCommand)
        gesture = isinstance(args, Gesture)
        desktop = isinstance(args, DesktopOpen)
        observation = isinstance(args, ObserveScreen)
        cid = uuid4().hex
        # Someone else's avatar answers exactly like a missing one, so its existence is not revealed.
        connection = self.owned(profile, args.device_id)
        if not connection:
            return self.error(cid, "avatar_unavailable")
        if not connection.authorized():
            self.disconnect(connection)
            return self.error(cid, "unauthorized")
        if not (
            connection.can_mail
            if mail
            else connection.can_observe
            if observation
            else connection.can_open
            if desktop
            else connection.can_gesture
            if gesture
            else connection.can_move
        ):
            return self.error(cid, "unsupported_capability")
        if connection.pending:
            return self.error(cid, "command_rejected")
        future = asyncio.get_running_loop().create_future()
        connection.pending = (cid, future, args)
        expires = (
            datetime.fromtimestamp(time.time() + args.ttl_seconds, timezone.utc).isoformat().replace("+00:00", "Z")
        )
        try:
            # One total deadline includes both socket send and device execution.
            async def exchange():
                await connection.socket.send_json(
                    envelope(
                        "command.mail"
                        if mail
                        else "command.observe_screen"
                        if observation
                        else "command.desktop_open"
                        if desktop
                        else "command.avatar_gesture"
                        if gesture
                        else "command.avatar_move_to",
                        {
                            "command_id": cid,
                            "expires_at": expires,
                            **args.model_dump(exclude={"device_id", "ttl_seconds"}, exclude_unset=mail),
                        },
                    )
                )
                return await future

            return await asyncio.wait_for(exchange(), args.ttl_seconds)
        except asyncio.TimeoutError:
            return self.error(cid, "command_expired")
        except Exception:
            self.disconnect(connection)
            return self.error(cid, "session_lost")
        finally:
            connection.pending = None

    def result(self, connection, kind, payload):
        if self.connections.get(connection.device_id) is not connection or not connection.pending:
            return
        cid, future, args = connection.pending
        if future.done() or payload["command_id"] != cid or kind == "command.accepted":
            return
        if not connection.authorized():
            future.set_result(self.error(cid, "unauthorized"))
            return
        if kind == "command.completed":
            if isinstance(args, MailCommand):
                raw = payload.get("mail_result")
                try:
                    if (not isinstance(raw, str) or len(json.dumps(raw).encode()) > 12000
                            or not isinstance(json.loads(raw), dict)
                            or payload.get("image") or payload.get("avatar") or payload.get("outcome")):
                        raise ValueError("Invalid mail result")
                except (ValueError, TypeError):
                    future.set_result(self.error(cid, "execution_failed"))
                    return
                future.set_result({"command_id": cid, "status": "completed", "mail": json.loads(raw)})
                return
            if payload.get("mail_result") is not None:
                future.set_result(self.error(cid, "execution_failed"))
                return
            if isinstance(args, ObserveScreen):
                image = payload.get("image")
                try:
                    if (
                        not image
                        or image.get("mime_type") != "image/jpeg"
                        or payload.get("avatar")
                        or payload.get("outcome")
                    ):
                        raise ValueError("Invalid capture result")
                    decode_observation(image["data_base64"])
                except (ValueError, KeyError, TypeError):
                    future.set_result(self.error(cid, "execution_failed"))
                    return
                future.set_result({"command_id": cid, "status": "completed", "image": image})
                return
            if payload.get("image"):
                future.set_result(self.error(cid, "execution_failed"))
                return
            if isinstance(args, DesktopOpen):
                expected = {"calculator_test": "verified_5", "spotify_play": "playing"}.get(args.action, "opened")
                allowed = {
                    "herdr_select": {"selected", "ambiguous", "not_open"},
                    "herdr_open": {"selected", "ambiguous", "project_missing"},
                }.get(args.action, {expected})
                if payload.get("outcome") in allowed and payload.get("avatar") is None:
                    future.set_result({"command_id": cid, "status": "completed", "outcome": payload["outcome"]})
                else:
                    future.set_result(self.error(cid, "execution_failed"))
                return
            avatar = payload.get("avatar")
            if (
                not avatar
                or avatar.get("moving") is not False
                or (
                    isinstance(args, Move)
                    and (
                        avatar.get("posture") != args.posture
                        or abs(avatar["screen_x"] - args.screen_x) > 0.01
                        or abs(avatar["screen_y"] - args.screen_y) > 0.01
                    )
                )
            ):
                future.set_result(self.error(cid, "execution_failed"))
                return
            future.set_result({"command_id": cid, "status": "completed", "avatar": payload.get("avatar")})
        elif kind == "command.error":
            future.set_result(self.error(cid, payload.get("code") or "execution_failed"))
