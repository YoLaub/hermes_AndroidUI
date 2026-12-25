"""Check that the relay reaches Gaston and that he reads pictures: `python -m gaston.probe`, in the relay container.

It sends one made-up picture and prints the outcome: no family data, no key, no model text.
"""
import base64
import os
import secrets
import sys
import urllib.error
from io import BytesIO

from PIL import Image, ImageDraw

from gaston.reasoning.hermes import HermesSettings, _post_json

TIMEOUT_SECONDS = 120.0


def _picture(marker: str) -> str:
    image = Image.new("RGB", (1200, 400), "white")
    ImageDraw.Draw(image).text((60, 150), marker, fill="black", font_size=80)
    output = BytesIO()
    image.save(output, format="JPEG", quality=92)
    return "data:image/jpeg;base64," + base64.b64encode(output.getvalue()).decode()


def _post_payload(url: str, headers: dict, body: dict, timeout: float) -> dict:
    return _post_json("POST", url, headers=headers, json=body, timeout=timeout)


def run(settings: HermesSettings, post=_post_payload, marker: str | None = None) -> int:
    if not settings.enabled:
        print("NOT CONFIGURED: no key in the environment nor in the secrets folder")
        return 2
    marker = marker or f"GASTON-{secrets.token_hex(3).upper()}"
    body = {"instructions": "Réponds uniquement par le texte visible dans l'image.", "store": False,
            "input": [{"role": "user", "content": [{"type": "input_text", "text": "Quel texte vois-tu ?"},
                                                   {"type": "input_image", "image_url": _picture(marker)}]}]}
    headers = {"Authorization": f"Bearer {settings.api_key}", "Content-Type": "application/json"}
    try:
        payload = post(f"{settings.base_url}/v1/responses", headers, body, TIMEOUT_SECONDS)
    except urllib.error.HTTPError as error:
        print(f"REFUSED: Hermes answered {error.code}")
        return 1
    except (OSError, ValueError) as error:  # its text may hold an address
        print(f"UNREACHABLE: {type(error).__name__}")
        return 1
    if marker in str(payload.get("output")):
        print("OK: Gaston answers and reads pictures")
        return 0
    print(f"ANSWERED, but the picture was not read (status: {payload.get('status')})")
    return 1


if __name__ == "__main__":
    sys.exit(run(HermesSettings.from_environment(os.environ)))
