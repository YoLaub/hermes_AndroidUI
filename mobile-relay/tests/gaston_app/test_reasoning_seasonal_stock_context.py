"""Season + real family stock must reach every recipe-generation prompt.

Covers issue #16: the model must favor in-season ingredients and stock that needs
using, must say explicitly when something is missing rather than assume it is
available, must never invent a stock state absent from the received context, and an
unavailable Hermes / incomplete context must still produce a safe response with no
durable write (this service never writes durably to begin with).

The prompt fragment itself is a pure function of typed/validated inputs, so most of
this is tested without any Hermes call — only a couple of tests confirm it actually
reaches the outgoing Hermes request via a stubbed `request` callable.
"""

import json

import pytest
from gaston.reasoning.hermes import (
    HermesResponsesClient,
    HermesSettings,
    _season_and_stock_prompt,
)
from gaston.reasoning.weekly_planning_models import WeeklyPlanningProduceRequest
from pydantic import ValidationError
from test_reasoning_conversations import _output
from test_reasoning_weekly_planning import _proposal, _request_body


def _client(request) -> HermesResponsesClient:
    return HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    )


class TestSeasonAndStockPromptFragment:
    """Pure, deterministic — no Hermes involved."""

    def test_in_season_abundance_names_the_season_and_the_stock_to_use(self) -> None:
        fragment = _season_and_stock_prompt(
            season="automne",
            inventory=[
                {"label": "courges", "status": "confirmed"},
                {"label": "poires", "status": "use_soon"},
            ],
            inventory_as_of="2026-09-14",
            inventory_freshness="fresh",
        )

        assert "automne" in fragment
        assert "courges (confirmed)" in fragment
        assert "poires (use_soon)" in fragment
        assert "use_soon" in fragment
        assert "2026-09-14" in fragment
        assert "N'invente jamais un état de stock" in fragment

    def test_no_season_given_forbids_assuming_one(self) -> None:
        fragment = _season_and_stock_prompt(
            season=None, inventory=[{"label": "riz", "status": "confirmed"}], inventory_as_of=None, inventory_freshness=None
        )

        assert "Aucune saison n'est fournie" in fragment
        assert "riz (confirmed)" in fragment

    def test_no_inventory_forbids_assuming_any_ingredient_is_available(self) -> None:
        fragment = _season_and_stock_prompt(season="hiver", inventory=[], inventory_as_of=None, inventory_freshness=None)

        assert "Aucun inventaire n'a été fourni" in fragment
        assert "ne suppose la disponibilité d'aucun ingrédient" in fragment

    def test_an_item_marked_out_is_never_treated_as_available(self) -> None:
        fragment = _season_and_stock_prompt(
            season=None, inventory=[{"label": "lait", "status": "out"}], inventory_as_of=None, inventory_freshness=None
        )

        assert "lait (out)" in fragment
        assert "marqué out" in fragment

    def test_malformed_inventory_items_are_dropped_not_hallucinated_around(self) -> None:
        fragment = _season_and_stock_prompt(
            season="été",
            inventory=[{"label": "", "status": "confirmed"}, {"status": "confirmed"}, "not-a-dict", {"label": "tomates", "status": "unknown-status"}],
            inventory_as_of=None,
            inventory_freshness=None,
        )

        assert "tomates" not in fragment
        assert "Aucun inventaire n'a été fourni" in fragment

    def test_stale_inventory_is_flagged_for_reverification(self) -> None:
        fragment = _season_and_stock_prompt(
            season="printemps",
            inventory=[{"label": "épinards", "status": "estimated"}],
            inventory_as_of="2026-09-01",
            inventory_freshness="stale",
        )

        assert "périmé" in fragment
        assert "2026-09-01" in fragment
        assert "revérifier le stock réel" in fragment

    def test_fresh_inventory_states_its_date_without_a_staleness_warning(self) -> None:
        fragment = _season_and_stock_prompt(
            season="printemps", inventory=[{"label": "épinards", "status": "estimated"}], inventory_as_of="2026-09-14", inventory_freshness="fresh"
        )

        assert "périmé" not in fragment
        assert "2026-09-14" in fragment

    def test_no_context_at_all_is_still_safe_and_deterministic(self) -> None:
        first = _season_and_stock_prompt(season=None, inventory=None, inventory_as_of=None, inventory_freshness=None)
        second = _season_and_stock_prompt(season=None, inventory=None, inventory_as_of=None, inventory_freshness=None)

        assert first == second
        assert "Aucune saison n'est fournie" in first
        assert "Aucun inventaire n'a été fourni" in first


class TestConversationPathCarriesSeasonAndStock:
    def test_season_and_family_stock_reach_the_hermes_instructions(self) -> None:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output('{"kind":"answer","message":"Bonjour","suggested_domains":[]}')

        context = {
            "season": "automne",
            "family_state": {
                "inventory": [{"label": "potiron", "status": "confirmed"}, {"label": "poireaux", "status": "use_soon"}],
                "inventory_as_of": "2026-09-14",
                "inventory_freshness": "fresh",
            },
        }

        _client(request).respond(message="On mange quoi ce soir ?", context=context)

        instructions = calls[0]["json"]["instructions"]
        assert "automne" in instructions
        assert "potiron (confirmed)" in instructions
        assert "poireaux (use_soon)" in instructions

    def test_stale_family_stock_is_flagged_to_the_model(self) -> None:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output('{"kind":"answer","message":"Bonjour","suggested_domains":[]}')

        context = {
            "family_state": {
                "inventory": [{"label": "yaourts", "status": "estimated"}],
                "inventory_as_of": "2026-09-01",
                "inventory_freshness": "stale",
            }
        }

        _client(request).respond(message="On mange quoi ce soir ?", context=context)

        assert "périmé" in calls[0]["json"]["instructions"]

    def test_missing_context_still_produces_a_safe_answer_no_durable_write(self) -> None:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output('{"kind":"answer","message":"Bonjour","suggested_domains":[]}')

        result = _client(request).respond(message="On mange quoi ce soir ?", context={})

        assert result.kind == "answer"
        instructions = calls[0]["json"]["instructions"]
        assert "Aucune saison n'est fournie" in instructions
        assert "Aucun inventaire n'a été fourni" in instructions

    def test_a_malformed_family_state_does_not_raise_and_stays_safe(self) -> None:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output('{"kind":"answer","message":"Bonjour","suggested_domains":[]}')

        result = _client(request).respond(message="On mange quoi ?", context={"family_state": "not-a-dict", "season": 42})

        assert result.kind == "answer"
        assert "Aucun inventaire n'a été fourni" in calls[0]["json"]["instructions"]
        assert "Aucune saison n'est fournie" in calls[0]["json"]["instructions"]


class TestWeeklyPlanningRequestCarriesSeasonAndStock:
    def test_season_and_inventory_as_of_and_freshness_are_accepted(self) -> None:
        request = WeeklyPlanningProduceRequest.model_validate(
            {
                **_request_body(),
                "season": "hiver",
                "inventory_as_of": "2026-09-14",
                "inventory_freshness": "fresh",
            }
        )

        assert request.season == "hiver"
        assert request.inventory_as_of == "2026-09-14"
        assert request.inventory_freshness == "fresh"

    def test_omitting_season_and_freshness_still_validates(self) -> None:
        request = WeeklyPlanningProduceRequest.model_validate(_request_body())

        assert request.season is None
        assert request.inventory_as_of is None
        assert request.inventory_freshness is None

    def test_an_invalid_season_is_rejected(self) -> None:
        with pytest.raises(ValidationError):
            WeeklyPlanningProduceRequest.model_validate({**_request_body(), "season": "été indien"})

    def test_freshness_without_a_date_is_rejected(self) -> None:
        with pytest.raises(ValidationError):
            WeeklyPlanningProduceRequest.model_validate({**_request_body(), "inventory_freshness": "stale"})

    def test_a_date_without_a_freshness_indicator_is_rejected(self) -> None:
        with pytest.raises(ValidationError):
            WeeklyPlanningProduceRequest.model_validate({**_request_body(), "inventory_as_of": "2026-09-14"})


class TestWeeklyPlanningRequestReachesHermes:
    def test_season_and_stock_reach_the_first_hermes_call(self) -> None:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return {"output": [{"type": "message", "content": [{"type": "output_text", "text": json.dumps(_proposal())}]}]}

        body = {
            **_request_body(),
            "season": "automne",
            "inventory_as_of": "2026-09-14",
            "inventory_freshness": "fresh",
        }
        produce_request = WeeklyPlanningProduceRequest.model_validate(body)

        _client(request).produce_weekly_planning(produce_request)

        instructions = calls[0]["json"]["instructions"]
        assert "automne" in instructions
        assert "Lentilles (confirmed)" in instructions

    def test_stale_inventory_is_flagged_on_every_repair_attempt(self) -> None:
        calls: list[dict[str, object]] = []
        bad_output = {"output": [{"type": "message", "content": [{"type": "output_text", "text": "not json"}]}]}
        good_output = {"output": [{"type": "message", "content": [{"type": "output_text", "text": json.dumps(_proposal())}]}]}
        responses = [bad_output, good_output]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return responses.pop(0)

        body = {
            **_request_body(),
            "season": "hiver",
            "inventory_as_of": "2026-08-01",
            "inventory_freshness": "stale",
        }
        produce_request = WeeklyPlanningProduceRequest.model_validate(body)

        _client(request).produce_weekly_planning(produce_request)

        assert len(calls) == 2
        for call in calls:
            assert "périmé" in call["json"]["instructions"]
