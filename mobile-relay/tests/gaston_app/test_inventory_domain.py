import pytest
from gaston.domain.inventory import StockObservation
from pydantic import ValidationError


@pytest.mark.parametrize(
    ("report", "expected_name"),
    [
        ("il n’y a plus de lait", "lait"),
        ("il n’y a plus de fromage blanc", "fromage blanc"),
        ("il n’y a plus de lait demi-écrémé", "lait demi-écrémé"),
        ("il n’y a plus de pomme d’amour", "pomme d’amour"),
        ("il n'y a plus d'oeufs", "oeufs"),
        ("il n’y a plus d’œufs", "œufs"),
    ],
)
def test_normalizes_an_unambiguous_parent_stock_observation(
    report: str, expected_name: str
) -> None:
    observation = StockObservation.from_parent_report(
        report,
        location="frigo",
    )

    assert observation.canonical_name == expected_name
    assert observation.status == "out"
    assert observation.source == "parent_report"


@pytest.mark.parametrize(
    ("changes", "expected_field"),
    [
        ({"canonical_name": "   "}, "canonical_name"),
        ({"canonical_name": "."}, "canonical_name"),
        ({"quantity_text": "-1 L"}, "quantity_text"),
        ({"quantity_text": "-.5 L"}, "quantity_text"),
        ({"quantity_text": "−1 L"}, "quantity_text"),
        ({"quantity_text": "－1 L"}, "quantity_text"),
        ({"status": "missing"}, "status"),
        ({"source": "manual"}, "source"),
    ],
)
def test_stock_observation_rejects_invalid_inventory_data(
    changes: dict[str, object], expected_field: str
) -> None:
    payload: dict[str, object] = {
        "canonical_name": "lait",
        "location": "frigo",
        "status": "confirmed",
        "quantity_text": "1 L",
        "confidence": 0.9,
        "source": "receipt_import",
        "note": "Brique entamée",
    }
    payload.update(changes)

    with pytest.raises(ValidationError) as error:
        StockObservation(**payload)

    assert expected_field in str(error.value)


@pytest.mark.parametrize(
    "report",
    [
        "Il n'y a plus de lait, sauf une brique",
        "il n’y a plus de lait sauf une brique",
        "il n’y a plus de lait (sauf une brique)",
        "il n’y a plus de lait — sauf une brique",
        "il n’y a plus de .",
        "il n’y a plus de lait (peut-être)",
        "il n’y a plus de lait ou presque",
        "il n’y a plus de lait et fromage",
        "il n’y a plus de lait ni fromage",
        "il n’y a plus de lait?",
        "il n’y a plus de lait...",
        "il n’y a plus d’œufs et lait",
        "il n’y a plus d’",
    ],
)
def test_parent_report_rejects_qualified_or_meaningless_item_name(report: str) -> None:
    with pytest.raises(ValueError, match="unsupported parent stock report|canonical_name"):
        StockObservation.from_parent_report(report, location="frigo")
