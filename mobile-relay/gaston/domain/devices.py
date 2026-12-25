from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator


class DeviceRegistration(BaseModel):
    """One parent device's FCM token, so pending-validation pushes can reach it (Epic 4)."""

    model_config = ConfigDict(extra="forbid", strict=True)

    fcm_registration_token: str = Field(min_length=1, max_length=4096)
    platform: Literal["android"] = "android"

    @field_validator("fcm_registration_token")
    @classmethod
    def token_must_not_be_blank(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("fcm_registration_token must not be blank")
        return normalized


class DeviceUnregistration(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    fcm_registration_token: str = Field(min_length=1, max_length=4096)

    @field_validator("fcm_registration_token")
    @classmethod
    def token_must_not_be_blank(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("fcm_registration_token must not be blank")
        return normalized
