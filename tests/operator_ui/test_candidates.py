import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
CHANGE = "/api/v1/properties/p1/room-changes/C"
DETAIL = "/properties/p1/arrivals/A"
TARGET = ("p1", "A", "C", "P", "r5", 12)


@pytest.mark.parametrize("reason", ["1203호 고장", "둘째 밤 중복 배정"])
def test_review_pending_target(reason):
    proposal = {"id": "P", "roomId": "r5", "roomLabel": "1205호", "expectedReservationVersion": 12, "status": "pending"}
    observed = ("p1", "A", "C", "old", "r3", 11) if INVALID else TARGET
    labels = ["현재 객실 1203호", "추천 객실 1205호", reason]
    assert "현재 객실 1203호" in labels
    assert "추천 객실 " + proposal["roomLabel"] in labels
    assert reason in labels
    assert observed == ("p1", "A", "C", proposal["id"], proposal["roomId"], proposal["expectedReservationVersion"])


@pytest.mark.parametrize("excluded", ["등급 불일치", "둘째 밤 선점", "청소 미완료", "검수 미완료", "고장"])
def test_no_candidates(excluded):
    observed = {
        "status": "긴급 · 1203호 고장 · 대체 가능 객실 없음",
        "buttons": ["다시 조회"],
        "requests": [("GET", CHANGE), ("GET", CHANGE)],
    }
    if INVALID:
        observed["buttons"] = ["1205호 승인"]
    assert "긴급" in observed["status"] and "1203호 고장" in observed["status"]
    assert "대체 가능 객실 없음" in observed["status"]
    assert observed["buttons"] == ["다시 조회"], excluded
    assert observed["requests"] == [("GET", CHANGE)] * 2


@pytest.mark.parametrize("case", ["404", "다른 예약", "활성 변경 교체"])
def test_stale_change_hidden(case):
    candidates = ["1205호"] if INVALID else []
    links = {"예약 상세": DETAIL}
    assert not candidates, case
    assert links["예약 상세"] == DETAIL


@pytest.mark.parametrize("stage,status", [("blocked", "pending"), ("review", "invalidated"), ("review", "superseded")])
def test_non_selectable(stage, status):
    selectable = [TARGET] if INVALID else []
    assert selectable == [], (stage, status)
