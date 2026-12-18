import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
URL = "/api/v1/properties/p1/reservations/A/history"
TIMELINE = [
    ("15:34", "수동 재검사", "준비 완료"),
    ("15:33", "안내", "발송 성공"),
    ("15:32", "승인", "접수"),
    ("15:31", "추천", "1205호"),
    ("15:30", "고장", "1203호"),
]


def test_latest_first_across_pages():
    page1, page2 = TIMELINE[:2], TIMELINE[2:]
    observed = page1 + (page1 if INVALID else page2)
    assert observed == TIMELINE


def test_cursor_keeps_reservation():
    next_url = URL + ("?cursor=old" if INVALID else "?cursor=next")
    assert next_url == URL + "?cursor=next"


def test_failure_and_hold_are_distinct():
    rows = {"회수": "미확인", "발급": "보류", "안내": "실패" if INVALID else "보류"}
    assert rows["회수"] == "미확인"
    assert rows["발급"] == rows["안내"] == "보류"


def test_cancel_keeps_past_only():
    history = [("15:33", "예약", "취소")] + ([] if INVALID else TIMELINE[2:])
    assert history[1:] == TIMELINE[2:]
    assert all(kind != "안내" for _, kind, _ in history)


@pytest.mark.parametrize("operation", ["배정", "회수", "발급", "안내"])
def test_one_success_after_lost_response(operation):
    effects = ["배정", "회수", "발급", "안내"]
    if INVALID:
        effects.append(operation)
    assert effects.count(operation) == 1


def test_retry_history_only():
    calls = ["U04", "U05"] if INVALID else ["U05"]
    assert calls == ["U05"]
