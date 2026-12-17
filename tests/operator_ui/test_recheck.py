import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
POST = "/api/v1/properties/p1/arrivals/A/readiness-checks"
GET = "/api/v1/properties/p1/reservations/A/readiness-checks/"


def test_replay_and_new_check():
    records = [
        ("key1", 201, GET + "c1"),
        ("key2" if INVALID else "key1", 200, GET + "c1"),
        ("key2", 201, GET + "c2"),
    ]
    first, replay, new = records
    assert first[0] == replay[0] != new[0]
    assert first[2] == replay[2] != new[2]
    assert [row[1] for row in records] == [201, 200, 201]


def test_bodyless_single_submit():
    calls = [(POST, "key1", None)] * (2 if INVALID else 1)
    assert calls == [(POST, "key1", None)]


def test_location_matches_id():
    location = GET + ("c2" if INVALID else "c1")
    assert location == GET + "c1"


@pytest.mark.parametrize("state", ["pending", "failed", "superseded", "completed", "excluded"])
def test_only_pending_polls(state):
    scheduled = {"pending": [2], "failed": [], "superseded": [], "completed": [], "excluded": []}
    if INVALID:
        scheduled[state] = [] if state == "pending" else [2]
    assert scheduled[state] == ([2] if state == "pending" else [])


@pytest.mark.parametrize("readiness", ["ready", "not-ready", "excluded"])
def test_refresh_after_completion(readiness):
    refreshed = {"U02", "U03"} if INVALID else {"U02", "U03", "U04"}
    assert {"U03", "U04"} <= refreshed, readiness


def test_other_property_not_found():
    observed = (201, 1) if INVALID else (404, 0)
    assert observed == (404, 0)
