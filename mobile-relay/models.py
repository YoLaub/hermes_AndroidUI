from typing import List, Literal, Optional

from pydantic import BaseModel, Field


class MobileElementInfo(BaseModel):
    element_ref: str
    class_name: Optional[str] = None
    text: Optional[str] = None
    content_desc: Optional[str] = None
    clickable: bool = False
    editable: bool = False
    scrollable: bool = False
    bounds: Optional[str] = None

class MobileScreenshot(BaseModel):
    """A downscaled JPEG of the target app, base64. Held in memory only, never stored or logged."""
    mime_type: str
    width: int
    height: int
    data: str

class MobileScreenData(BaseModel):
    screen_revision: str
    package_name: str
    title: Optional[str] = None
    elements: List[MobileElementInfo] = Field(default_factory=list)
    screenshot: Optional[MobileScreenshot] = None

class MobileCalendarEvent(BaseModel):
    """The only calendar fields the relay accepts: anything else the phone sends is dropped on parsing."""
    title: Optional[str] = None
    start_ms: int
    end_ms: int
    location: Optional[str] = None
    all_day: bool = False
    event_id: Optional[str] = None

class MobileSmsItem(BaseModel):
    """The only SMS fields the relay accepts. Anything else the phone sends is dropped on parsing."""
    sender: str = "?"
    date_ms: int
    text: Optional[str] = None
    incoming: bool = True

class MobileCallItem(BaseModel):
    who: str = "?"
    direction: str = "other"
    date_ms: int
    duration_sec: int = 0

class MobileCommandArguments(BaseModel):
    image_path: Optional[str] = None
    # image_save only: the single-use id the agent phone fetches the image with.
    image_id: Optional[str] = None
    element_ref: Optional[str] = None
    text: Optional[str] = None
    direction: Optional[str] = None
    x: Optional[int] = None
    y: Optional[int] = None
    days: Optional[int] = None
    to: Optional[str] = None
    # launch_app only: the app to open. Set only for a standing profile; otherwise the session's target is launched.
    package: Optional[str] = None
    # Calendar write (create / update / delete). Dates are local to the phone, "2026-10-07T15:00".
    event_id: Optional[str] = None
    title: Optional[str] = None
    start: Optional[str] = None
    end: Optional[str] = None
    location: Optional[str] = None

class MobileCommand(BaseModel):
    protocol: str = "mobile-control/1"
    type: str = "command"
    command_id: str
    session_id: str
    device_id: Optional[str] = None
    operation: str
    target_package: str
    screen_revision: Optional[str] = None
    expires_at: Optional[int] = None
    arguments: Optional[MobileCommandArguments] = None

class MobileCommandResult(BaseModel):
    protocol: str = "mobile-control/1"
    type: str = "result"
    command_id: str
    status: str # "success", "rejected", "error"
    error_code: Optional[str] = None
    executed_at: Optional[int] = None
    message: Optional[str] = None
    data: Optional[MobileScreenData] = None
    calendar_events: Optional[List[MobileCalendarEvent]] = None
    sms: Optional[List[MobileSmsItem]] = None
    calls: Optional[List[MobileCallItem]] = None

class MobileSessionStartMsg(BaseModel):
    protocol: str = "mobile-control/1"
    type: str = "session_start"
    session_id: str
    target_package: str
    allowed_profile: str
    mode: str
    duration_seconds: int
    allow_screenshots: bool = False
    allow_calendar: bool = False
    allow: List[str] = Field(default_factory=list)

class MobileSessionEndMsg(BaseModel):
    protocol: str = "mobile-control/1"
    type: str = "session_end"
    session_id: str
    reason: str = "user_cancelled"

class MobileAuthMsg(BaseModel):
    protocol: str = "mobile-control/1"
    type: str = "auth"
    device_id: str
    device_token: str

class PairingGenerateRequest(BaseModel):
    # AETHER avatars pair through /api/aether/pair/*, which binds them to a profile.
    # "agent_phone" is a phone dedicated to the agent: the admin pairs it, and it is bound to `phone-agent`.
    device_kind: Literal["android", "agent_phone"] = "android"
    user_id: Optional[str] = "admin"

class PairingGenerateResponse(BaseModel):
    code: str
    expires_in_seconds: int = 300

class PairingVerifyRequest(BaseModel):
    device_kind: Literal["android", "agent_phone"] = "android"
    code: str
    device_id: str
    device_name: Optional[str] = "Android Phone"
    current_device_token: Optional[str] = None
    admin_token: Optional[str] = None

class PairingVerifyResponse(BaseModel):
    ok: bool
    device_token: Optional[str] = None
    error: Optional[str] = None
