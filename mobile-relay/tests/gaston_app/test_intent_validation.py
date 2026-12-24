def test_an_intent_with_a_non_text_label_is_a_validation_error_not_a_crash(parent_client) -> None:
    response = parent_client.post("/api/gaston/intents", json={"type": "add_shopping_item", "payload": {"label": 5}})

    assert response.status_code == 422
