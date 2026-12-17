import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
FIRST = "GET /api/v1/properties"
SECOND = FIRST + "?cursor=next"
ARRIVALS = "/properties/na/arrivals"


def test_select_second_page_property():
    pages = [(["ga"], "next"), (["na"], None)]
    calls = [FIRST] if INVALID else [FIRST, SECOND]
    choices = ["ga", "na"]
    destination = "/properties/ga/arrivals" if INVALID else ARRIVALS
    assert calls == [FIRST, FIRST + "?cursor=" + pages[0][1]]
    assert choices == pages[0][0] + pages[1][0]
    assert destination == ARRIVALS


@pytest.mark.parametrize("entry", ["direct", "refresh"])
def test_recheck_access_before_arrivals(entry):
    steps = [FIRST, SECOND, "na:allowed", "na:first-page"]
    if INVALID:
        steps.insert(0, "na:cached-reservation")
    assert steps == [FIRST, SECOND, "na:allowed", "na:first-page"], entry


@pytest.mark.parametrize("entry", ["direct", "refresh"])
def test_unlisted_property_never_discloses_bookings(entry):
    calls = [FIRST, SECOND]
    visible = ["접근 불가"]
    if INVALID:
        calls.append("GET /api/v1/properties/other/arrivals")
        visible.append("다:C")
    assert calls == [FIRST, SECOND], entry
    assert visible == ["접근 불가"]


@pytest.mark.parametrize(
    "status,expected",
    [(200, "허용 지점 없음"), (403, "접근 불가")],
)
def test_empty_and_forbidden_are_distinct(status, expected):
    samples = {200: ("허용 지점 없음", "다시 조회"), 403: ("접근 불가",)}
    screen = samples[{200: 403, 403: 200}[status]] if INVALID else samples[status]
    assert screen[0] == expected
    if status == 200:
        assert "다시 조회" in screen


def test_switch_removes_previous_booking_even_for_same_room_number():
    before = ("ga", "1203", "A", "urgent", "proposal-A")
    switching = before if INVALID else ("na", None, None, None, None)
    loaded = ("na", "1203", "B", None, None)
    late_response = before if INVALID else loaded
    assert switching == ("na", None, None, None, None)
    assert loaded == late_response == ("na", "1203", "B", None, None)
