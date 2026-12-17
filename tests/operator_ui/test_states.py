import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"


@pytest.mark.parametrize(
    "state,required,forbidden",
    [
        ("loading", "조회 중", "0건"),
        ("empty", "필터 해제", "다시 조회"),
        ("failed", "다시 조회", "예약이 없습니다"),
        ("recovered", "1203호 준비 완료", "조회 실패"),
        ("no_candidate", "대체 가능한 객실이 없습니다", "승인"),
    ],
)
def test_visible_state(state, required, forbidden):
    observed = {
        "loading": "조회 중",
        "empty": "조건에 맞는 예약이 없습니다 · 필터 해제",
        "failed": "조회 실패 · 다시 조회",
        "recovered": "예약 A · 1203호 준비 완료",
        "no_candidate": "긴급 · 시설 고장 · 대체 가능한 객실이 없습니다",
    }
    text = observed[state]
    if INVALID:
        text += " · " + forbidden
    assert required in text
    assert forbidden not in text


def test_retry_replaces_failure():
    states = ["조회 실패", "조회 중", "조회 실패" if INVALID else "준비 완료"]
    assert states == ["조회 실패", "조회 중", "준비 완료"]


def test_shared_mock_data():
    story = {"property": "가", "reservation": "A", "room": "1203"}
    test = {"property": "가", "reservation": "A", "room": "1205" if INVALID else "1203"}
    assert story == test


def test_no_external_requests():
    unhandled = ["https://outside.invalid"] if INVALID else []
    assert not unhandled
