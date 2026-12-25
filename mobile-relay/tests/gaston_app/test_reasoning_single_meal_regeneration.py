import json

import pytest
from gaston.reasoning.hermes import (
    ConversationOutputError,
    HermesResponsesClient,
    HermesSettings,
    _single_meal_repair_instructions,
)
from test_reasoning_conversations import _output


def _full_planning() -> dict[str, object]:
    return {
        "preparation_active": "15 min",
        "cooking_or_waiting": "25 min",
        "duration_total": "40 min",
        "difficulty": "facile",
        "essential_equipment": ["four"],
    }


def _recipe(name: str = "Gratin de courgettes") -> dict[str, object]:
    return {
        "name": name,
        "status": "proposée",
        "type_repas": "dîner",
        "portions": 4,
        "objective": "repas familial",
        "source": "proposition Gaston",
        "description": "Un dîner simple.",
        "planning": _full_planning(),
        "compatibility": {},
        "ingredients": [{"name": "courgettes", "quantity": 3, "unit": "pièces", "status": "à vérifier", "note": ""}],
        "shopping_impact": {},
        "preparation": ["Cuire les courgettes."],
        "attention_points": "Vérifier la cuisson.",
        "service_and_variants": {},
        "conservation": {},
        "traceability": {},
    }


def _proposal(name: str = "Gratin de courgettes", date: str = "2026-09-03", meal_type: str = "dîner") -> dict[str, object]:
    return {
        "kind": "proposal",
        "message": "Voici une autre idée pour ce repas.",
        "proposal": {
            "recipe": _recipe(name),
            "menu_slot": {"date": date, "meal_type": meal_type, "timezone": "Europe/Paris"},
        },
        "suggested_domains": ["meals"],
        "durable_change_applied": False,
    }


def _context(**overrides: object) -> dict[str, object]:
    context: dict[str, object] = {
        "allowed_domains": ["meals"],
        "requested_output": "single_meal",
        "menu_slot": {"date": "2026-09-03", "meal_type": "dîner"},
        "excluded_recipe_names": ["Blanquette de veau"],
        "family_state": {"inventory": [], "confirmed_menu": []},
    }
    context.update(overrides)
    return context


def _client(request) -> HermesResponsesClient:
    return HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    )


class TestSingleMealRequest:
    def test_the_slot_and_the_recipes_to_avoid_reach_the_model(self) -> None:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(_proposal()))

        _client(request).respond(message="Une autre idée pour ce repas.", context=_context())

        sent = json.dumps(calls[0]["json"], ensure_ascii=False)
        assert "2026-09-03" in sent
        assert "Blanquette de veau" in sent

    def test_a_recipe_for_the_requested_slot_is_accepted(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_proposal()))

        answer = _client(request).respond(message="Une autre idée.", context=_context())

        assert answer.kind == "proposal"
        assert answer.proposal["menu_slot"]["date"] == "2026-09-03"


class TestSingleMealRejection:
    def test_a_narrative_answer_is_repaired_into_a_proposal(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [
            {"kind": "answer", "message": "Je peux te proposer plusieurs choses.", "suggested_domains": ["meals"]},
            _proposal(),
        ]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[len(calls) - 1]))

        answer = _client(request).respond(message="Une autre idée.", context=_context())

        assert len(calls) == 2
        assert answer.kind == "proposal"

    def test_a_recipe_placed_in_another_slot_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_proposal(date="2026-09-05")))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_a_recipe_the_parent_has_already_been_shown_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_proposal(name="Blanquette de veau")))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_an_excluded_recipe_is_matched_regardless_of_case_and_spacing(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_proposal(name="  blanQuette   de veau ")))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_the_repair_attempt_names_the_slot_and_the_recipes_to_avoid(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [_proposal(name="Blanquette de veau"), _proposal(name="Gratin de courgettes")]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[len(calls) - 1]))

        answer = _client(request).respond(message="Une autre idée.", context=_context())

        assert answer.kind == "proposal"
        repair = json.dumps(calls[1]["json"], ensure_ascii=False)
        assert "Blanquette de veau" in repair
        assert "2026-09-03" in repair

    def test_a_proposal_without_a_recipe_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(
                json.dumps(
                    {
                        "kind": "proposal",
                        "message": "Voici.",
                        "proposal": {"type": "report_stock", "label": "lait", "status": "out", "location": "frigo"},
                        "suggested_domains": ["stocks"],
                        "durable_change_applied": False,
                    },
                ),
            )

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_an_ordinary_conversation_is_left_untouched(self) -> None:
        """Without the explicit request, a narrative answer stays a valid reply."""

        def request(*_args, **_kwargs):
            return _output(
                json.dumps({"kind": "answer", "message": "Bonjour.", "suggested_domains": ["meals"]}),
            )

        answer = _client(request).respond(
            message="Bonjour", context={"allowed_domains": ["meals"]},
        )

        assert answer.kind == "answer"


def _incomplete(**recipe_overrides: object) -> dict[str, object]:
    proposal = _proposal()
    proposal["proposal"]["recipe"].update(recipe_overrides)
    return proposal


class TestTechnicalSheetIsUsable:
    """An empty technical sheet card is worse than a refusal: the parent sees a blank recipe."""

    def test_a_recipe_missing_its_planning_details_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(planning={"duration_total": "40 min"})))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_a_recipe_without_equipment_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(planning={**_full_planning(), "essential_equipment": []})))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_a_recipe_whose_portions_are_not_a_number_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(portions="quatre")))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_a_recipe_without_preparation_steps_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(preparation=[])))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_a_recipe_without_ingredients_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(ingredients=[])))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_a_blank_attention_point_is_refused(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(attention_points="   ")))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())

    def test_a_complete_recipe_is_accepted(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(planning=_full_planning())))

        answer = _client(request).respond(message="Une autre idée.", context=_context())

        assert answer.kind == "proposal"

    def test_an_incomplete_recipe_is_repaired_once(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [_incomplete(planning={"duration_total": "40 min"}), _incomplete(planning=_full_planning())]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[len(calls) - 1]))

        answer = _client(request).respond(message="Une autre idée.", context=_context())

        assert len(calls) == 2
        assert answer.kind == "proposal"


class TestFailureIsDiagnosable:
    """A refusal the operator cannot explain is a refusal they cannot fix."""

    def _reason_logged(self, caplog, reply: dict[str, object]) -> list[str]:
        def request(*_args, **_kwargs):
            return _output(json.dumps(reply))

        with caplog.at_level("WARNING"):
            try:
                _client(request).respond(message="Une autre idée.", context=_context())
            except ConversationOutputError:
                pass
        return [record.getMessage() for record in caplog.records]

    def test_a_slot_mismatch_is_named_in_the_logs(self, caplog) -> None:
        messages = self._reason_logged(caplog, _proposal(date="2026-09-05"))

        assert any("reason=slot_mismatch" in message for message in messages)

    def test_an_already_shown_recipe_is_named_in_the_logs(self, caplog) -> None:
        messages = self._reason_logged(caplog, _proposal(name="Blanquette de veau"))

        assert any("reason=recipe_already_shown" in message for message in messages)

    def test_an_unrenderable_sheet_is_named_in_the_logs(self, caplog) -> None:
        messages = self._reason_logged(caplog, _incomplete(portions="quatre"))

        assert any("reason=incomplete_technical_sheet" in message for message in messages)

    def test_a_narrative_answer_is_named_in_the_logs(self, caplog) -> None:
        messages = self._reason_logged(
            caplog, {"kind": "answer", "message": "Je ne sais pas.", "suggested_domains": ["meals"]}
        )

        assert any("reason=not_a_proposal" in message for message in messages)

    def test_the_logs_never_carry_the_recipe_or_the_family_content(self, caplog) -> None:
        messages = self._reason_logged(caplog, _proposal(name="Blanquette de veau"))

        assert messages
        for message in messages:
            assert "Blanquette" not in message
            assert "courgettes" not in message


class TestTheMissingFieldIsNamed:
    """One deploy must be enough to know which field Hermes keeps omitting."""

    def _reason(self, caplog, **recipe_overrides: object) -> str:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_incomplete(**recipe_overrides)))

        with caplog.at_level("WARNING"):
            try:
                _client(request).respond(message="Une autre idée.", context=_context())
            except ConversationOutputError:
                pass
        return " ".join(record.getMessage() for record in caplog.records)

    def test_a_missing_planning_block_is_named(self, caplog) -> None:
        assert "fields=planning," in self._reason(caplog, planning="15 min")

    def test_each_missing_duration_is_named(self, caplog) -> None:
        assert "planning.difficulty" in self._reason(caplog, planning={**_full_planning(), "difficulty": ""})

    def test_missing_equipment_is_named(self, caplog) -> None:
        assert "planning.essential_equipment" in self._reason(
            caplog, planning={**_full_planning(), "essential_equipment": []}
        )

    def test_textual_portions_are_named(self, caplog) -> None:
        assert "portions" in self._reason(caplog, portions="quatre")

    def test_missing_steps_are_named(self, caplog) -> None:
        assert "preparation" in self._reason(caplog, preparation=[])

    def test_missing_ingredients_are_named(self, caplog) -> None:
        assert "ingredients" in self._reason(caplog, ingredients=[])

    def test_missing_attention_points_are_named(self, caplog) -> None:
        assert "attention_points" in self._reason(caplog, attention_points="  ")

    def test_every_missing_field_is_reported_at_once(self, caplog) -> None:
        message = self._reason(caplog, portions="quatre", preparation=[], attention_points=" ")

        assert "portions" in message
        assert "preparation" in message
        assert "attention_points" in message

    def test_the_field_name_is_all_that_travels(self, caplog) -> None:
        message = self._reason(caplog, portions="quatre")

        assert "quatre" not in message
        assert "courgettes" not in message


class TestProgressiveRepairClosesTheLastGap:
    """The first repair fixed almost everything: don't throw that work away over one field."""

    def test_a_second_targeted_repair_fixes_the_remaining_field(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [
            _incomplete(planning={"duration_total": "40 min"}),  # attempt 1: broadly incomplete
            _incomplete(attention_points="  "),  # repair 1: only attention_points left
            _proposal(),  # repair 2: complete
        ]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[len(calls) - 1]))

        answer = _client(request).respond(message="Une autre idée.", context=_context())

        assert len(calls) == 3
        assert answer.kind == "proposal"

    def test_the_second_repair_names_exactly_what_is_still_missing(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [
            _incomplete(planning={"duration_total": "40 min"}),
            _incomplete(attention_points="  "),
            _proposal(),
        ]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[len(calls) - 1]))

        _client(request).respond(message="Une autre idée.", context=_context())

        second_repair_instructions = calls[2]["json"]["instructions"]
        assert "attention_points" in second_repair_instructions
        # Each Hermes call is stateless: it never sees its own previous answer. Dropping
        # the full checklist here does not "focus" the model, it starves it of the
        # requirements it needs to rebuild the whole recipe, and it regresses.
        assert "planning.preparation_active" in second_repair_instructions

    def test_a_second_repair_that_still_fails_gives_up(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [
            _incomplete(planning={"duration_total": "40 min"}),
            _incomplete(attention_points="  "),
            _incomplete(attention_points=""),
        ]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[min(len(calls) - 1, 2)]))

        with pytest.raises(ConversationOutputError):
            _client(request).respond(message="Une autre idée.", context=_context())
        assert len(calls) == 3

    def test_a_repair_that_is_already_complete_does_not_trigger_a_third_call(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [_incomplete(planning={"duration_total": "40 min"}), _proposal()]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[len(calls) - 1]))

        answer = _client(request).respond(message="Une autre idée.", context=_context())

        assert len(calls) == 2
        assert answer.kind == "proposal"


class TestEveryRepairAttemptIsLogged:
    """Only the initial attempt was logged: both repair rounds went silent."""

    def _log(self, caplog, replies: list[dict[str, object]]) -> str:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[min(len(calls) - 1, len(replies) - 1)]))

        with caplog.at_level("WARNING"):
            try:
                _client(request).respond(message="Une autre idée.", context=_context())
            except ConversationOutputError:
                pass
        return " ".join(record.getMessage() for record in caplog.records)

    def test_a_still_broken_first_repair_is_logged(self, caplog) -> None:
        message = self._log(
            caplog,
            [
                _incomplete(planning={"duration_total": "40 min"}),
                _incomplete(attention_points="  "),
                _proposal(),
            ],
        )

        assert message.count("event=single_meal_rejected") == 2
        assert "fields=attention_points" in message

    def test_a_still_broken_second_repair_is_logged_too(self, caplog) -> None:
        message = self._log(
            caplog,
            [
                _incomplete(planning={"duration_total": "40 min"}),
                _incomplete(attention_points="  "),
                _incomplete(attention_points=""),
            ],
        )

        assert message.count("event=single_meal_rejected") == 3

    def test_a_repair_that_succeeds_logs_only_the_attempt_it_fixed(self, caplog) -> None:
        message = self._log(caplog, [_incomplete(planning={"duration_total": "40 min"}), _proposal()])

        assert message.count("event=single_meal_rejected") == 1


class TestSecondRepairNeverStarvesTheModel:
    """A live regression: dropping the checklist on the second call made things worse."""

    def test_the_second_repair_still_states_every_technical_sheet_requirement(self) -> None:
        calls: list[dict[str, object]] = []
        replies = [
            _incomplete(planning={"duration_total": "40 min"}),
            _incomplete(attention_points="  "),
            _proposal(),
        ]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(replies[len(calls) - 1]))

        _client(request).respond(message="Une autre idée.", context=_context())

        second_repair_instructions = calls[2]["json"]["instructions"]
        for required in (
            "portions",
            "planning.preparation_active",
            "planning.cooking_or_waiting",
            "planning.duration_total",
            "planning.difficulty",
            "planning.essential_equipment",
            "ingredients",
            "preparation",
            "attention_points",
        ):
            assert required in second_repair_instructions


class TestRepairShowsAConcreteExample:
    """attention_points was the one field that survived two full-checklist repairs
    live, six times in a row. Prose listing field names is weak; a literal filled
    example is what the weekly-planning path already relies on for the same schema
    and never has this problem with.
    """

    def test_the_repair_shows_a_filled_technical_sheet_example(self) -> None:
        instructions = _single_meal_repair_instructions(_context())

        assert '"attention_points":"' in instructions
        assert '"preparation_active":"' in instructions
        assert '"essential_equipment":[' in instructions

    def test_the_example_attention_points_is_a_real_sentence_not_a_placeholder(self) -> None:
        instructions = _single_meal_repair_instructions(_context())

        example = instructions.split('"attention_points":"', 1)[1].split('"', 1)[0]
        assert len(example) > 15
        assert example != "..."
