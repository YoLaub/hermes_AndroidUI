from tab_janitor import plan_cleanup


def test_only_unresponsive_pages_are_closed():
    close, open_blank = plan_cleanup(["a", "b", "c"], unresponsive={"b"})
    assert close == ["b"]
    assert open_blank is False


def test_nothing_to_do_when_every_page_answers():
    assert plan_cleanup(["a", "b"], unresponsive=set()) == ([], False)


def test_a_blank_tab_is_opened_before_closing_the_last_ones():
    close, open_blank = plan_cleanup(["a", "b"], unresponsive={"a", "b"})
    assert close == ["a", "b"]
    assert open_blank is True


def test_ids_that_are_no_longer_pages_are_ignored():
    assert plan_cleanup(["a"], unresponsive={"gone"}) == ([], False)


def test_no_pages_means_nothing_to_close():
    assert plan_cleanup([], unresponsive=set()) == ([], False)
