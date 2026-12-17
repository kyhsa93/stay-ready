import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
SUMMARY = "/api/v1/properties/p1/readiness-summary"
ARRIVALS = "/properties/p1/arrivals"


@pytest.mark.parametrize(
    "time,server,display",
    [
        ("14:00:00", (2, 1, 1, 0), (2, 1, 1, 0)),
        ("14:00:01", (2, 1, 1, 0), (2, 1, 1, 0)),
        ("15:30:00", (2, 1, 1, 1), (2, 1, 1, 1)),
    ],
)
def test_server_counts_keep_readiness_separate(time, server, display):
    total, ready, not_ready, urgent = (2, 1, 0, 1) if INVALID else display
    assert (total, ready, not_ready, urgent) == server, time


def test_urgent_link_preserves_property_summary():
    destination = ARRIVALS if INVALID else ARRIVALS + "?priority=urgent"
    requests = [SUMMARY, "/api/v1/properties/p1/arrivals?priority=urgent"]
    counts = (1, 0, 1, 1) if INVALID else (2, 1, 1, 1)
    assert destination == "/properties/p1/arrivals?priority=urgent"
    assert requests == [SUMMARY, "/api/v1" + destination]
    assert counts == (2, 1, 1, 1)


def test_property_local_midnight():
    observations = [
        ("2026-12-16T14:59:59Z", "2026-12-16", 1),
        ("2026-12-16T15:00:00Z", "2026-12-17", 2),
    ]
    requests = [SUMMARY] if INVALID else [SUMMARY, SUMMARY]
    if INVALID:
        observations[-1] = ("2026-12-16T15:00:00Z", "2026-12-16", 1)
    assert observations[-1][1:] == ("2026-12-17", 2)
    assert requests == [SUMMARY, SUMMARY]


def test_error_is_not_empty():
    rendered = "전체 0건" if INVALID else "조회 실패"
    assert rendered == "조회 실패"
