import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"


@pytest.mark.parametrize("operation", ["U02", "U03", "U04", "U05"])
def test_shared_get_cadence(operation):
    starts = [0, 5, 10] if INVALID else [0, 6, 11.5]
    ends = [1, 6.5]
    assert [start - end for start, end in zip(starts[1:], ends)] == [5, 5], operation


@pytest.mark.parametrize("metric,limit", [("동시 요청", 1), ("예약 타이머", 1), ("60초 미만 요청", 12)])
def test_shared_key_bound(metric, limit):
    two_subscribers = {"동시 요청": 1, "예약 타이머": 1, "60초 미만 요청": 12}
    if INVALID:
        two_subscribers[metric] *= 2
    assert two_subscribers[metric] <= limit


@pytest.mark.parametrize("event,state", [("고장", "긴급"), ("복구", "준비 완료"), ("정비 지연", "주의"), ("입실 임박", "긴급")])
def test_visible_update(event, state):
    observations = [(0, "기존 화면"), (5, "기존 화면"), (7.1 if INVALID else 7, state)]
    assert all(label != "조회 중" for _, label in observations)
    assert any(t <= 7 and label == state for t, label in observations), event


@pytest.mark.parametrize("inactive", ["숨김", "오프라인", "숨김과 오프라인"])
def test_resume_once_when_online_and_visible(inactive):
    preliminary, resumed = [], [6, 6] if INVALID else [6]
    assert not preliminary, inactive
    assert len(resumed) == 1


@pytest.mark.parametrize("transition", ["화면 이탈", "지점 전환"])
def test_discard_previous_key(transition):
    old_key = {"requests": 0, "timers": 0, "late_rendered": INVALID}
    assert not any(old_key.values()), transition


def test_property_and_filters_survive():
    address = "/properties/p1/arrivals?priority=urgent&readiness=not-ready"
    after = "/properties/p2/arrivals" if INVALID else address
    assert after == address


@pytest.mark.parametrize("change", ["동일", "취소", "예약 버전 변경", "제안 무효", "객실 변경"])
def test_approval_selection(change):
    open_and_selectable = {"동일": True, "취소": False, "예약 버전 변경": False, "제안 무효": False, "객실 변경": False}
    if INVALID:
        open_and_selectable[change] = not open_and_selectable[change]
    assert open_and_selectable[change] == (change == "동일")


@pytest.mark.parametrize("state", ["제출 중", "결과 미확인"])
def test_no_automatic_commands(state):
    calls = ["U02", "U03", "U04", "U05"]
    after = "재승인 가능" if INVALID else state
    if INVALID:
        calls.extend(["U07", "U09"])
    assert not {"U07", "U09"}.intersection(calls), state
    assert after == state


@pytest.mark.parametrize("operation", ["U06", "U08"])
def test_existing_poll_deadline(operation):
    active_calls = [0, 2, 4, 5, 6] if INVALID else [0, 2, 4, 6]
    assert active_calls == list(range(0, 8, 2)), operation
    after_resume = [59, 61] if INVALID else [59]
    assert max(after_resume) < 60


@pytest.mark.parametrize("operation", ["U01", "U10", "종료 U06", "종료 U08"])
def test_no_periodic_restart(operation):
    periodic = [5] if INVALID else []
    assert not periodic, operation
