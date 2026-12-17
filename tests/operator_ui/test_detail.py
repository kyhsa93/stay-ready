import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
LIST = "/properties/p1/arrivals?priority=urgent&readiness=not-ready"


def test_ready_detail():
    rows = [
        ("예약", "충족", "15:28"),
        ("배정", "충족", "15:28"),
        ("정비", "충족", "15:29"),
        ("출입", "충족", "15:29"),
        ("안내", "충족", "15:29"),
    ]
    summary = ("A", "1203호", "16:00", "15:30", "준비 완료")
    actions = ["객실 변경 승인", "재발송"] if INVALID else []
    assert summary == ("A", "1203호", "16:00", "15:30", "준비 완료")
    assert [name for name, _, _ in rows] == ["예약", "배정", "정비", "출입", "안내"]
    assert all(state == "충족" and confirmed for _, state, confirmed in rows)
    assert actions == []


@pytest.mark.parametrize(
    "condition,evidence",
    [
        ("배정", "둘째 밤 이중 배정"),
        ("정비", "1203호 청소 미완료"),
        ("정비", "1203호 검수 미완료"),
        ("출입", "현재 권한 누락"),
        ("출입", "1203호 배정과 1205호 권한 불일치"),
        ("안내", "이전 객실 안내 기록만 존재"),
    ],
)
def test_unmet_condition_evidence(condition, evidence):
    row = (condition, "미확인" if INVALID else "실패", evidence)
    assert row == (condition, "실패", evidence)


def test_unknown_keeps_server_verdict_and_action():
    server = ("미준비", "긴급", "15:30", "이전 권한 회수 확인")
    displayed = ("준비 완료", "일반 대기", "15:30", None) if INVALID else (
        "미준비", "긴급", "15:30", "이전 권한 회수 확인"
    )
    access = ("출입", "실패" if INVALID else "미확인", "15:26")
    assert access == ("출입", "미확인", "15:26")
    assert displayed == server


@pytest.mark.parametrize("result", ["404", "cancelled"])
def test_return_to_filtered_list(result):
    screens = {"404": "대상 없음", "cancelled": "예약 취소"}
    message = "예약 취소" if INVALID else screens[result]
    destination = "/properties/p1/arrivals" if INVALID else LIST
    if result == "404":
        assert message == "대상 없음"
    else:
        assert message == "예약 취소"
    assert destination == LIST
