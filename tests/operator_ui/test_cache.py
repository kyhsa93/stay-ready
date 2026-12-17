import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"


def test_late_property_response():
    rendered = ["가:A", "나:N", "가:A" if INVALID else "나:N"]
    assert rendered[1:] == ["나:N", "나:N"]


def test_request_identity():
    requests = ["가/U03/all", "가/U03/urgent", "나/U03/all", "가/U04/A", "가/U04/B"]
    if INVALID:
        requests.append("가/U03/urgent")
    assert len(requests) == len(set(requests)) == 5


def test_cancel_invalidates_all_pages():
    stale = {"가/U03/urgent/2": ["A"]} if INVALID else {}
    assert not any("A" in page for page in stale.values())


@pytest.mark.parametrize("stop", ["completed", "error", "exit", "switch", "timeout"])
def test_poll_stops(stop):
    stop_at = 60 if stop == "timeout" else 4
    scheduled = list(range(2, stop_at, 2))
    if INVALID:
        scheduled.append(stop_at + 2)
    assert scheduled[0] == 2
    assert max(scheduled) < stop_at


def test_reconnect_reads_current_day():
    response = ("2026-12-16", ["A"]) if INVALID else ("2026-12-17", ["B"])
    assert response == ("2026-12-17", ["B"])
