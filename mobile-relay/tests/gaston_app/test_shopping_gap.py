from gaston.domain.shopping import ShoppingListItemDraft
from gaston.domain.shopping_gap import (
    RecipeNeed,
    missing_for_recipes,
    needs_from_meal_plan,
    needs_from_recipe,
    reconcile_weekly_items,
    without_already_listed,
)


def _stock(label: str, availability: str = "confirmed", **extra: object) -> dict[str, object]:
    return {"label": label, "availability": availability, **extra}


def _need(recipe: str, *ingredients: tuple[str, str, str]) -> RecipeNeed:
    return RecipeNeed(
        recipe_name=recipe,
        ingredients=[{"name": n, "quantity": q, "unit": u} for n, q, u in ingredients],
    )


def _labels(items: list[ShoppingListItemDraft]) -> list[str]:
    return [item.label for item in items]


def test_an_ingredient_already_in_stock_is_not_listed() -> None:
    gap = missing_for_recipes(
        [_need("Poulet rôti", ("poulet", "800", "g"), ("carottes", "1", "kg"))],
        [_stock("poulet")],
    )

    assert _labels(gap) == ["carottes"]
    assert gap[0].quantity_text == "1 kg"
    assert gap[0].reason == "Pour : Poulet rôti"


def test_an_ingredient_absent_from_stock_is_listed() -> None:
    assert _labels(missing_for_recipes([_need("Pâtes", ("pâtes", "500", "g"))], [])) == ["pâtes"]


def test_out_and_low_stock_count_as_missing_but_estimated_and_use_soon_as_available() -> None:
    gap = missing_for_recipes(
        [_need("Soupe", ("lait", "1", "L"), ("beurre", "50", "g"), ("œufs", "2", ""), ("crème", "20", "cl"))],
        [_stock("lait", "out"), _stock("beurre", "low"), _stock("oeufs", "estimated"), _stock("crème", "use_soon")],
    )

    assert _labels(gap) == ["lait", "beurre"]
    assert gap[1].reason == "Stock faible. Pour : Soupe"


def test_matching_ignores_case_accents_ligatures_plurals_and_filler_words() -> None:
    gap = missing_for_recipes(
        [_need("Omelette", ("Œufs", "6", ""), ("pommes de terre", "4", ""), ("lait demi-écrémé", "10", "cl"))],
        [_stock("oeuf"), _stock("Pomme de terre"), _stock("lait")],
    )

    assert gap == []


def test_available_in_one_place_wins_over_out_in_another() -> None:
    gap = missing_for_recipes(
        [_need("Crêpes", ("lait", "50", "cl"))],
        [_stock("lait", "out", location="cellier"), _stock("lait", "confirmed", location="frigo")],
    )

    assert gap == []


def test_an_unrelated_stock_item_does_not_cover_an_ingredient() -> None:
    gap = missing_for_recipes([_need("Gâteau", ("sucre", "100", "g"))], [_stock("sel"), _stock("farine")])

    assert _labels(gap) == ["sucre"]


def test_a_more_specific_stock_label_covers_the_plain_ingredient() -> None:
    """Known leniency: matching is by shared words, so "sucre glace" covers "sucre".
    A false "covered" is preferred to nagging for something the family plainly owns."""
    assert missing_for_recipes([_need("Gâteau", ("sucre", "100", "g"))], [_stock("sucre glace")]) == []


def test_the_same_ingredient_across_recipes_is_merged() -> None:
    gap = missing_for_recipes(
        [
            _need("Omelette", ("œufs", "6", "")),
            _need("Gâteau", ("Oeufs", "3", ""), ("farine", "200", "g")),
            _need("Pain", ("farine", "1", "kg")),
        ],
        [],
    )

    by_label = {item.label: item for item in gap}
    assert by_label["œufs"].quantity_text == "9"
    assert by_label["œufs"].reason == "Pour : Omelette, Gâteau"
    assert by_label["farine"].quantity_text == "200 g + 1 kg"


def test_free_text_quantity_is_kept_as_is() -> None:
    gap = missing_for_recipes([_need("Poulet", ("herbes", "à discrétion", ""))], [])

    assert gap[0].quantity_text == "à discrétion"


def test_a_recipe_dict_becomes_a_need() -> None:
    need = needs_from_recipe(
        {"name": "Gratin", "ingredients": [{"name": "courgettes", "quantity": 800, "unit": "g"}, "junk", {"quantity": "1"}]}
    )

    assert need.recipe_name == "Gratin"
    assert [i["name"] for i in need.ingredients] == ["courgettes"]
    assert need.ingredients[0]["quantity"] == "800"


def test_a_meal_plan_becomes_one_need_per_meal_with_a_sheet() -> None:
    needs = needs_from_meal_plan(
        [
            {"recipe_name": "Lentilles", "technical_sheet": {"ingredients": [{"name": "lentilles", "quantity": "300", "unit": "g"}]}},
            {"recipe_name": "Sans fiche", "technical_sheet": None},
        ]
    )

    assert [n.recipe_name for n in needs] == ["Lentilles"]


def test_weekly_reconciliation_trusts_the_recipes_over_the_model_list() -> None:
    llm_items = [
        ShoppingListItemDraft(label="lait", quantity_text="2 L"),  # in stock -> dropped
        ShoppingListItemDraft(label="carottes", quantity_text="beaucoup"),  # a recipe ingredient -> recomputed
        ShoppingListItemDraft(label="café", quantity_text="1 paquet"),  # extra the model wanted -> kept
    ]
    needs = [_need("Poulet", ("poulet", "800", "g"), ("carottes", "1", "kg"), ("lait", "20", "cl"))]

    result = reconcile_weekly_items(llm_items, needs, [_stock("lait"), _stock("poulet")])

    assert _labels(result) == ["carottes", "café"]
    assert result[0].quantity_text == "1 kg"


def test_weekly_reconciliation_drops_model_extras_the_family_already_has() -> None:
    result = reconcile_weekly_items(
        [ShoppingListItemDraft(label="café"), ShoppingListItemDraft(label="thé")],
        [_need("Poulet", ("poulet", "800", "g"))],
        [_stock("café"), _stock("poulet")],
    )

    assert _labels(result) == ["thé"]


def test_weekly_reconciliation_keeps_the_model_list_when_everything_is_covered() -> None:
    """A proposal cannot carry an empty list, so an all-in-stock week keeps the model's own."""
    llm_items = [ShoppingListItemDraft(label="café")]

    result = reconcile_weekly_items(llm_items, [_need("Poulet", ("poulet", "800", "g"))], [_stock("poulet"), _stock("café")])

    assert result == llm_items


def test_weekly_reconciliation_is_capped_at_the_proposal_limit() -> None:
    needs = [_need("Gros menu", *((f"ingrédient {n}", "1", "") for n in range(130)))]

    assert len(reconcile_weekly_items([ShoppingListItemDraft(label="x")], needs, [])) == 100


def test_inventory_rows_may_use_status_instead_of_availability() -> None:
    gap = missing_for_recipes([_need("Pâtes", ("pâtes", "500", "g"))], [{"label": "pâtes", "status": "confirmed"}])

    assert gap == []


def test_items_already_waiting_on_the_list_are_filtered_out() -> None:
    items = [ShoppingListItemDraft(label="carottes"), ShoppingListItemDraft(label="oignons")]

    assert _labels(without_already_listed(items, ["Carotte", "lait"])) == ["oignons"]
