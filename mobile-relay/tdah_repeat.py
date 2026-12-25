"""When a repeating task comes back (SPEC-tdah-hermes §12.8): dates only, no storage."""
import calendar
import re
from datetime import date, datetime, timedelta
from typing import Optional
from zoneinfo import ZoneInfo

PARIS = ZoneInfo("Europe/Paris")  # the person's day, as for Budget's bank schedule
INTERVAL = re.compile(r"^([1-9][0-9]?) (day|week|month)$", re.ASCII)
# What a new occurrence keeps from the one just done.
_KEPT = ("kind", "title", "note", "group_id", "project_id", "review_hint", "duration_min", "repeat_every",
         "repeat_fixed", "delegated_to")


def local_day(moment: datetime) -> date:
    return moment.astimezone(PARIS).date()


def _plus(day: date, interval: str, times: int = 1) -> date:
    count, unit = INTERVAL.match(interval).groups()
    count = int(count) * times
    if unit != "month":
        return day + timedelta(days=count * (7 if unit == "week" else 1))
    months = day.year * 12 + day.month - 1 + count
    year, month = divmod(months, 12)
    return date(year, month + 1, min(day.day, calendar.monthrange(year, month + 1)[1]))


def _day(moment: Optional[str]) -> Optional[date]:
    try:
        return date.fromisoformat(moment[:10]) if moment else None
    except ValueError:  # due_at is only checked for its shape
        return None


def next_day(interval: str, fixed: bool, due: Optional[date], today: date) -> date:
    """`fixed`: the first planned day after both today and the day just done, so missed ones never pile up;
    otherwise one interval after today."""
    if not fixed or due is None:
        return _plus(today, interval)
    times = 1
    while _plus(due, interval, times) <= today:
        times += 1
    return _plus(due, interval, times)


def next_occurrence(item: dict, today: date) -> dict:
    """The values of the item that follows `item`, done today: still someone else's if it was theirs, its reminder as
    far from its day as before and at the same time."""
    due = _day(item["due_at"])
    day = next_day(item["repeat_every"], bool(item["repeat_fixed"]), due, today)
    values = {key: item[key] for key in _KEPT if item[key] is not None}
    values["due_at"] = day.isoformat() + (item["due_at"][10:] if due else "")
    values["state"] = "delegated" if item["state"] == "delegated" else "open"
    reminder = _day(item["remind_at"])
    if reminder is not None:
        moved = day + (reminder - due) if due else day
        values["remind_at"] = moved.isoformat() + item["remind_at"][10:]
    return values
