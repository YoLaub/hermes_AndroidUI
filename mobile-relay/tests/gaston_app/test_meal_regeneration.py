from pathlib import Path

import pytest
from gaston.api import menu_regenerations as regenerations_api
from gaston.api import today as today_api
from gaston.domain.intents import Proposal


def _freeze_at_week_start(monkeypatch) -> None:
    class FixedDateTime:
        @classmethod
        def now(cls, _zone):
            from datetime import datetime

            return datetime(2026, 8, 31, 10, 0)

        @classmethod
        def fromisoformat(cls, value):
            from datetime import datetime

            return datetime.fromisoformat(value)

    monkeypatch.setattr(today_api, "datetime", FixedDateTime)
    monkeypatch.setattr(regenerations_api, "datetime", FixedDateTime)


def _weekly_plan(proposal_id: str = "week-plan") -> Proposal:
    return Proposal(
        proposal_id=proposal_id,
        status="pending_confirmation",
        effect="Retenir la proposition de Gaston pour examen parental",
        durable_change_applied=False,
        owner_parent_id="test-parent",
        details={
            "type": "shopping_list",
            "contract": "family.shopping-proposal/v1",
            "title": "Courses de la semaine",
            "items": [{"label": "lait"}],
            "meal_plan": [
                {
                    "date": f"2026-08-{day:02}" if day == 31 else f"2026-09-{day:02}",
                    "meal_type": meal_type,
                    "recipe_name": f"Repas {day}-{meal_type}",
                }
                for day in [31, 1, 2, 3, 4, 5, 6]
                for meal_type in ("déjeuner", "dîner")
            ],
        },
    )


def _recipe(name: str = "Gratin de courgettes") -> dict[str, object]:
    return {
        "name": name,
        "status": "proposée",
        "type_repas": "dîner",
        "portions": 4,
        "objective": "repas familial",
        "source": "proposition Gaston",
        "description": "Un dîner simple.",
        "planning": {
            "preparation_active": "15 min",
            "cooking_or_waiting": "25 min",
            "duration_total": "40 min",
            "difficulty": "facile",
            "essential_equipment": ["four"],
        },
        "compatibility": {},
        "ingredients": [{"name": "courgettes", "quantity": 3, "unit": "pièces", "status": "à vérifier", "note": ""}],
        "shopping_impact": {},
        "preparation": ["Cuire les courgettes."],
        "attention_points": "Vérifier la cuisson.",
        "service_and_variants": {},
        "conservation": {},
        "traceability": {},
    }


class FakeReasoner:
    """Records the context so the boundary can be asserted without a real service."""

    def __init__(self, reply: dict[str, object] | None = None, error: Exception | None = None) -> None:
        self.reply = reply
        self.error = error
        self.contexts: list[dict[str, object]] = []

    def respond_to_conversation(self, *, conversation_id: str, message: str, context: dict[str, object]):
        self.contexts.append(context)
        if self.error is not None:
            raise self.error
        return self.reply


@pytest.fixture
def reasoner(monkeypatch, tmp_path: Path) -> FakeReasoner:
    from gaston.services.inventory import SQLiteInventoryStore

    fake = FakeReasoner(
        reply={
            "kind": "proposal",
            "message": "Voici une autre idée.",
            "proposal": {
                "recipe": _recipe(),
                "menu_slot": {"date": "2026-09-03", "meal_type": "dîner", "timezone": "Europe/Paris"},
            },
            "suggested_domains": ["meals"],
        },
    )
    monkeypatch.setattr(regenerations_api, "_reasoning_client", lambda: fake)
    monkeypatch.setattr(regenerations_api, "inventory_store", SQLiteInventoryStore(tmp_path / "inventory.db"))
    monkeypatch.setattr(
        regenerations_api.proposal_store,
        "list_confirmations",
        lambda **_kwargs: [(_weekly_plan(), "test-parent")],
    )
    monkeypatch.setattr(regenerations_api.proposal_store, "list_pending", lambda **_kwargs: [])
    _freeze_at_week_start(monkeypatch)
    return fake


class TestPastMenuSlotIsProtected:
    def test_regenerating_a_meal_for_a_date_already_past_is_rejected(self, parent_client, reasoner, monkeypatch) -> None:
        class FixedDateTime:
            @classmethod
            def now(cls, _zone):
                from datetime import datetime

                return datetime(2026, 9, 4, 10, 0)

        monkeypatch.setattr(regenerations_api, "datetime", FixedDateTime)

        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 409

    def test_regenerating_a_meal_for_today_or_later_is_unaffected(self, parent_client, reasoner, monkeypatch) -> None:
        class FixedDateTime:
            @classmethod
            def now(cls, _zone):
                from datetime import datetime

                return datetime(2026, 9, 3, 10, 0)

        monkeypatch.setattr(regenerations_api, "datetime", FixedDateTime)

        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 201


class TestRegenerateOneMeal:
    def test_a_pending_proposal_is_returned_for_the_requested_slot(self, parent_client, reasoner) -> None:
        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 201
        body = response.json()
        assert body["status"] == "pending_confirmation"
        assert body["durable_change_applied"] is False
        assert body["details"]["recipe"]["name"] == "Gratin de courgettes"
        assert body["details"]["menu_slot"]["date"] == "2026-09-03"

    def test_the_slot_and_the_dishes_already_shown_reach_the_reasoner(self, parent_client, reasoner) -> None:
        parent_client.post("/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"})

        context = reasoner.contexts[0]
        assert context["requested_output"] == "single_meal"
        assert context["menu_slot"] == {"date": "2026-09-03", "meal_type": "dîner"}
        assert "Repas 3-dîner" in context["excluded_recipe_names"]

    def test_nothing_durable_is_written_before_the_parent_confirms(self, parent_client, reasoner, monkeypatch) -> None:
        saved: list[Proposal] = []
        monkeypatch.setattr(regenerations_api.proposal_store, "save", lambda proposal: saved.append(proposal) or proposal)

        parent_client.post("/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"})

        assert len(saved) == 1
        assert saved[0].durable_change_applied is False
        assert saved[0].status == "pending_confirmation"

    def test_regenerating_a_meal_pushes_the_proposal_to_the_parents(self, parent_client, reasoner, monkeypatch, tmp_path: Path) -> None:
        from gaston.services import notifications as notifications_service
        from gaston.services.devices import SQLiteDeviceStore
        from test_notification_dispatch import RecordingSender

        devices = SQLiteDeviceStore(tmp_path / "devices.db")
        devices.register(parent_id="test-parent", fcm_token="tok", platform="android")
        monkeypatch.setattr(notifications_service, "device_store", devices)
        sender = RecordingSender()
        monkeypatch.setattr(notifications_service, "FcmSender", lambda _settings: sender)

        response = parent_client.post("/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"})

        assert response.status_code == 201
        assert len(sender.calls) == 1
        assert sender.calls[0][1] == {
            "type": "pending_validation",
            "proposalId": response.json()["proposal_id"],
            "subject": "Gratin de courgettes",
        }

    def test_the_proposal_belongs_to_the_calling_parent(self, parent_client, reasoner, monkeypatch) -> None:
        saved: list[Proposal] = []
        monkeypatch.setattr(regenerations_api.proposal_store, "save", lambda proposal: saved.append(proposal) or proposal)

        parent_client.post("/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"})

        assert saved[0].owner_parent_id == "test-parent"


class TestRegenerationRejection:
    def test_a_slot_outside_the_current_menu_is_not_found(self, parent_client, reasoner) -> None:
        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-12-25", "meal_type": "dîner"}
        )

        assert response.status_code == 404
        assert response.json() == {"detail": "menu slot not found"}
        assert reasoner.contexts == []

    def test_an_unknown_meal_type_is_rejected(self, parent_client, reasoner) -> None:
        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "brunch"}
        )

        assert response.status_code == 422

    def test_a_malformed_date_is_rejected(self, parent_client, reasoner) -> None:
        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "03/09/2026", "meal_type": "dîner"}
        )

        assert response.status_code == 422

    def test_a_narrative_answer_is_not_turned_into_a_proposal(self, parent_client, reasoner) -> None:
        reasoner.reply = {"kind": "answer", "message": "Je ne sais pas.", "suggested_domains": ["meals"]}

        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 502

    def test_a_recipe_placed_in_another_slot_is_refused(self, parent_client, reasoner) -> None:
        reasoner.reply = {
            "kind": "proposal",
            "message": "Voici.",
            "proposal": {
                "recipe": _recipe(),
                "menu_slot": {"date": "2026-09-05", "meal_type": "dîner", "timezone": "Europe/Paris"},
            },
            "suggested_domains": ["meals"],
        }

        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 502

    def test_an_unavailable_reasoner_is_a_service_failure_not_a_proposal(self, parent_client, reasoner) -> None:
        reasoner.error = TimeoutError("gaston-internal is down")

        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 503


class TestTechnicalSheetIsUsable:
    """The app renders the sheet from the recipe; an unrenderable one is a failure here."""

    def _reply_with(self, **recipe_overrides: object) -> dict[str, object]:
        recipe = _recipe()
        recipe.update(recipe_overrides)
        return {
            "kind": "proposal",
            "message": "Voici.",
            "proposal": {
                "recipe": recipe,
                "menu_slot": {"date": "2026-09-03", "meal_type": "dîner", "timezone": "Europe/Paris"},
            },
            "suggested_domains": ["meals"],
        }

    def test_a_recipe_that_cannot_render_a_sheet_is_refused(self, parent_client, reasoner) -> None:
        reasoner.reply = self._reply_with(planning={"duration_total": "40 min"})

        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 502

    def test_textual_portions_are_refused(self, parent_client, reasoner) -> None:
        reasoner.reply = self._reply_with(portions="quatre")

        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 502

    def test_no_proposal_is_stored_when_the_sheet_cannot_be_built(self, parent_client, reasoner, monkeypatch) -> None:
        saved: list[Proposal] = []
        monkeypatch.setattr(regenerations_api.proposal_store, "save", lambda proposal: saved.append(proposal) or proposal)
        reasoner.reply = self._reply_with(preparation=[])

        parent_client.post("/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"})

        assert saved == []

    def test_a_complete_recipe_still_passes(self, parent_client, reasoner) -> None:
        response = parent_client.post(
            "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
        )

        assert response.status_code == 201


class TestFailureIsDiagnosable:
    """A 502 the operator cannot explain is a 502 they cannot fix."""

    def _post(self, parent_client, caplog):
        with caplog.at_level("WARNING"):
            response = parent_client.post(
                "/api/gaston/menu/regenerations", json={"date": "2026-09-03", "meal_type": "dîner"}
            )
        return response, [record.getMessage() for record in caplog.records]

    def test_a_narrative_answer_is_named_in_the_logs(self, parent_client, reasoner, caplog) -> None:
        reasoner.reply = {"kind": "answer", "message": "Je ne sais pas.", "suggested_domains": ["meals"]}

        response, messages = self._post(parent_client, caplog)

        assert response.status_code == 502
        assert any("reason=not_a_proposal" in message for message in messages)

    def test_a_wrong_slot_is_named_in_the_logs(self, parent_client, reasoner, caplog) -> None:
        reasoner.reply = {
            "kind": "proposal",
            "message": "Voici.",
            "proposal": {
                "recipe": _recipe(),
                "menu_slot": {"date": "2026-09-05", "meal_type": "dîner", "timezone": "Europe/Paris"},
            },
            "suggested_domains": ["meals"],
        }

        _response, messages = self._post(parent_client, caplog)

        assert any("reason=slot_mismatch" in message for message in messages)

    def test_an_unrenderable_sheet_is_named_in_the_logs(self, parent_client, reasoner, caplog) -> None:
        recipe = _recipe()
        recipe["portions"] = "quatre"
        reasoner.reply = {
            "kind": "proposal",
            "message": "Voici.",
            "proposal": {
                "recipe": recipe,
                "menu_slot": {"date": "2026-09-03", "meal_type": "dîner", "timezone": "Europe/Paris"},
            },
            "suggested_domains": ["meals"],
        }

        _response, messages = self._post(parent_client, caplog)

        assert any("reason=incomplete_technical_sheet" in message for message in messages)

    def test_the_logs_never_carry_the_recipe_or_the_family_content(self, parent_client, reasoner, caplog) -> None:
        reasoner.reply = {"kind": "answer", "message": "Ce soir, un gratin de courgettes.", "suggested_domains": ["meals"]}

        _response, messages = self._post(parent_client, caplog)

        assert messages
        for message in messages:
            assert "courgettes" not in message
            assert "gratin" not in message.lower()
