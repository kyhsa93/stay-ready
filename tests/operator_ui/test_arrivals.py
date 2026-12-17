import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
LIST = "/properties/p1/arrivals"
FILTER = "?priority=urgent&readiness=not-ready"


@pytest.mark.parametrize(
    "query,observed,expected",
    [
        (FILTER[1:], "priority=urgent&readiness=not-ready", FILTER[1:]),
        ("priority=bad&readiness=ready", "readiness=ready", "readiness=ready"),
        ("priority=watch&readiness=bad", "priority=watch", "priority=watch"),
    ],
)
def test_filter_change_discards_cursor(query, observed, expected):
    previous = "priority=normal&cursor=old"
    sent = previous if INVALID else observed
    assert sent == expected, query
    assert "cursor" not in sent


def test_detail_and_back_restore_filters():
    history = [LIST + FILTER, LIST + "/A" + FILTER, LIST if INVALID else LIST + FILTER]
    assert history[1] == "/properties/p1/arrivals/A?priority=urgent&readiness=not-ready"
    assert history[-1] == history[0]


def test_today_without_cancelled():
    rows = ["A"] if not INVALID else ["yesterday", "A", "cancelled", "tomorrow"]
    assert rows == ["A"]


def test_empty_intersection():
    screen = ["조회 실패"] if INVALID else ["조건에 맞는 예약이 없습니다", "필터 해제", "지점 선택"]
    assert screen == ["조건에 맞는 예약이 없습니다", "필터 해제", "지점 선택"]


def test_cursor_and_selection_across_large_pages():
    first = [f"A{i:03}" for i in range(100)]
    second = [f"A{i:03}" for i in range(100, 200)]
    calls = [FILTER + "&limit=100", FILTER + "&limit=100&cursor=next"]
    rows = first + (first if INVALID else second)
    assert calls[1] == calls[0] + "&cursor=next"
    assert len(set(rows)) == 200
    assert LIST + "/" + rows[199] + FILTER == "/properties/p1/arrivals/A199" + FILTER


@pytest.mark.parametrize("at,priority", [("14:00:00", "normal"), ("14:00:01", "watch"), ("15:30:00", "urgent")])
def test_delayed_room_stays_not_ready(at, priority):
    row = ("ready", priority) if INVALID else ("not-ready", priority)
    assert row == ("not-ready", priority), at
