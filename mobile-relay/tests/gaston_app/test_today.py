from fastapi.testclient import TestClient


def test_today_returns_only_sanitized_parent_read_model(parent_client: TestClient) -> None:
    response = parent_client.get("/api/gaston/today")

    assert response.status_code == 200
    payload = response.json()
    assert payload == {
        "meals": [],
        "week_meals": [],
        "tasks": [],
        "alerts": [],
        "pending_confirmations": [],
    }
    serialized = str(payload)
    for forbidden in (".md", "gaston-wiki", ".git", "private_memory", "token"):
        assert forbidden not in serialized
