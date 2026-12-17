"""SC-01·02·11·30 모의 API에서 화면별 사유 노출 확인."""

import os
from urllib.parse import urlsplit

import pytest

URL = os.getenv("SR_REASON_URL")
NOW = "2026-12-16T15:30:00+09:00"
CODES = ["assignment-unavailable", "future-code"]


def respond(route):
    path = urlsplit(route.request.url).path
    row = dict(reservationId="A", roomId="1203", checkInAt=NOW, readiness="not-ready",
               priority="urgent", reasonCodes=CODES)
    met = dict(status="met", lastConfirmedAt=NOW, reasonCode=None)
    if path.endswith("/properties"):
        data = dict(items=[dict(id="ga", name="가", timeZone="Asia/Seoul")], nextCursor=None)
    elif path.endswith("/readiness-summary"):
        data = dict(localDate=NOW[:10], asOf=NOW, total=1, ready=0, notReady=1, urgent=1)
    elif path.endswith("/arrivals"):
        data = dict(items=[row], nextCursor=None)
    elif path.endswith("/arrivals/A"):
        conditions = dict.fromkeys(("reservation", "housekeeping", "access", "notice"), met)
        conditions["assignment"] = dict(met, status="unknown", reasonCode=CODES[0])
        data = dict(row, conditions=conditions, lastCheckedAt=NOW, reservationVersion=1,
                    activeRoomChangeId=None, recommendedAction="상태 확인")
    elif path.endswith("/history"):
        data = dict(items=[dict(kind="recheck", result="not-ready", occurredAt=NOW,
                                operationKey=None, roomChangeId=None,
                                reason="out-of-service,grant-missing,future-code")], nextCursor=None)
    elif path.endswith("/readiness-checks"):
        location = "/api/v1/properties/ga/reservations/A/readiness-checks/c1"
        return route.fulfill(status=201, headers={"Location": location},
                             json=dict(id="c1", requestedAt=NOW, status="pending"))
    elif path.endswith("/readiness-checks/c1"):
        data = dict(id="c1", requestedAt=NOW, status="failed", reasonCode=CODES[1])
    else:
        return route.abort()
    route.fulfill(json=data)


@pytest.mark.skipif(not URL, reason="로컬 빌드 주소 필요")
@pytest.mark.parametrize("view", ["list", "detail", "history", "recheck"])
def test_reasons(view):
    from playwright.sync_api import sync_playwright

    assert urlsplit(URL).hostname in ("127.0.0.1", "localhost")
    with sync_playwright() as api:
        browser = api.chromium.launch()
        page = browser.new_page(locale="ko-KR", viewport={"width": 390, "height": 844})
        page.route("**/api/**", respond)
        page.goto(URL + "/properties/ga/arrivals" + ("" if view == "list" else "/A"))
        if view == "list":
            panel = page.get_by_role("listitem")
        elif view == "detail":
            panel = page.get_by_role("region", name="준비 조건")
        elif view == "history":
            page.get_by_role("button", name="이력 보기").click()
            panel = page.get_by_role("region", name="처리 이력").get_by_role("listitem")
        else:
            page.get_by_role("button", name="입실 준비 재검사").click()
            panel = page.get_by_role("alert").filter(has_text="재검사 실패")
        text = panel.inner_text(timeout=6000)
        assert not any(code in text for code in CODES), text
        if view == "history":
            assert "객실 사용 불가" in text and "현재 권한 누락" in text
        if view != "detail":
            assert text.count("사유 확인 필요") == 1, text
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        browser.close()
