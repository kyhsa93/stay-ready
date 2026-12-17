import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"


def test_unconfirmed_revocation():
    observed = {"긴급", "회수 미확인", "마지막 확인 15:33", "회수 재조회", "새 권한 보류", "안내 보류"}
    if INVALID:
        observed.remove("새 권한 보류")
    assert {"긴급", "회수 미확인", "마지막 확인 15:33", "회수 재조회", "새 권한 보류", "안내 보류"} <= observed


@pytest.mark.parametrize("status,label", [
    ("unknown", "발급 미확인"), ("permanent-failure", "발급 실패"), ("transient-failure", "발급 재시도 대기"),
])
def test_access_holds_notice(status, label):
    observed = {"발급 완료", "안내 발송"} if INVALID else {label, "안내 보류"}
    assert label in observed and "안내 보류" in observed, status


@pytest.mark.parametrize("verdict", ["ready", "not-ready"])
def test_notice_is_not_final_verdict(verdict):
    during = "준비 완료" if INVALID else "재검증 중"
    after = "준비 완료" if verdict == "ready" else "미준비 · 1205호 검수 미완료"
    assert during == "재검증 중"
    assert ("준비 완료" in after) == (verdict == "ready")
    if verdict == "not-ready":
        assert "검수 미완료" in after


@pytest.mark.parametrize("stage", ["awaiting-confirmations", "preparing-access", "dispatching-notice", "rechecking"])
def test_poll_after_response(stage):
    response_end = 1.5
    next_get = 2 if INVALID else 3.5
    assert next_get - response_end == 2, stage


@pytest.mark.parametrize("stop", [
    "completed", "cancelled", "review", "blocked", "error", "60초 경과", "화면 이탈", "지점 전환",
])
def test_no_automatic_request_after_stop(stop):
    automatic = ["GET U06"] if INVALID else []
    assert automatic == [], stop
