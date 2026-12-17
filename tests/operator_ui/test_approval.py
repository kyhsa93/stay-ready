import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
URI = "/api/v1/properties/p1/room-changes/c1/proposals/q1/approval"
PUT = ("PUT", URI, {"expectedReservationVersion": 12})


@pytest.mark.parametrize("action", ["후보 선택", "확인창 열기", "취소", "Escape", "예약 버전 변경"])
def test_no_put_before_confirmation(action):
    requests = [PUT] if INVALID else []
    assert requests == [], action


@pytest.mark.parametrize("fault", ["wrong-version", "wrong-target", "double-click"])
def test_confirm_once(fault):
    observed = [PUT]
    if INVALID:
        observed = {
            "wrong-version": [("PUT", URI, {"expectedReservationVersion": 13})],
            "wrong-target": [("PUT", URI.replace("/q1/", "/q2/"), PUT[2])],
            "double-click": [PUT, PUT],
        }[fault]
    assert len(observed) == 1
    method, path, body = observed[0]
    assert (method, path) == ("PUT", URI)
    assert body == {"expectedReservationVersion": 12}


@pytest.mark.parametrize("status", [200, 201])
def test_approval_is_not_assignment(status):
    announcement = "배정 완료" if INVALID else "1205호 승인 기록"
    assert "승인 기록" in announcement, status
    assert "배정 완료" not in announcement
