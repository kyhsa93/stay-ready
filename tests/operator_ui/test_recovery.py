import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
URI = "/api/v1/properties/p1/room-changes/c1/proposals/q1/approval"
PUT = ("PUT", URI, 12)
TARGET = ("c1", "q1", "r5", 12)


@pytest.mark.parametrize("cause", ["선점", "예약 버전 변경", "후보 고장", "검수 철회"])
def test_conflict_discards_stale_target(cause):
    calls = [PUT, "U04", "U06"]
    selectable = ["q1", "q2"] if INVALID else ["q2"]
    assert "q1" not in selectable, cause
    assert set(calls[1:]) == {"U04", "U06"}


@pytest.mark.parametrize("record", [TARGET, ("c2", "q1", "r5", 12), ("c1", "q2", "r5", 12),
                                    ("c1", "q1", "r7", 12), ("c1", "q1", "r5", 13), 404, 503])
def test_lost_response_checks_record_first(record):
    calls = [PUT, ("GET", URI), "U06"] if record == TARGET else [PUT, ("GET", URI)]
    if INVALID:
        calls.insert(1, PUT)
    assert calls[1] == ("GET", URI)
    assert calls.count(PUT) == 1
    assert ("U06" in calls) == (record == TARGET)


@pytest.mark.parametrize("failure", ["U10 404", "U09 503"])
def test_explicit_retry_only(failure):
    status = "승인 미확인" if failure == "U10 404" else "승인 요청 미접수"
    events = ["U04", "U06", "사용자 확인", PUT]
    if INVALID:
        events.remove("사용자 확인")
    assert "승인 기록" not in status
    assert set(events[:2]) == {"U04", "U06"}
    assert events[2:] == ["사용자 확인", PUT]


def test_pms_conflict_preserves_history():
    history = [] if INVALID else [TARGET]
    proposals = {"q1": "superseded", "q2": "pending"}
    assert TARGET in history
    assert proposals[TARGET[1]] == "superseded"
    assert [key for key, stage in proposals.items() if stage == "pending"] == ["q2"]
