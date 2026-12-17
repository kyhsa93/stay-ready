"""SC-02·30 실제 운영자 승인, 재검사 및 모의 원장 대조."""

import json
import os
from pathlib import Path

import pytest
from playwright.sync_api import expect, sync_playwright

from tests.compose_startup import FAULT, run, services, summary, until


@pytest.mark.skipif(os.getenv("RUN_OPERATOR_BROWSER") != "1", reason="브라우저 통합 선택 필요")
@pytest.mark.parametrize("taken", [False, True])
def test_browser_approval(run, taken):
    def compose(mode, *args, **kwargs):
        return run(mode, *args, bad=dict(SIM_ROOM_COUNT="3", E2E_CLOCK="2026-12-16T15:30:00+09:00"), **kwargs)

    def sql(statement):
        return compose("demo", "exec", "-T", "database", "sh", "-c",
                       'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                       "test", statement).stdout.strip()

    def effects():
        return sql("""
            SELECT
              (SELECT COUNT(*) FROM proposal_approval),
              (SELECT COUNT(*) FROM mock_assignment WHERE reservation_id='A' AND room_id='1205' AND origin='approved'),
              (SELECT COUNT(*) FROM mock_access_grant WHERE reservation_id='A' AND room_id='1203' AND revoked_at IS NOT NULL),
              (SELECT COUNT(*) FROM mock_access_grant WHERE reservation_id='A' AND room_id='1205' AND revoked_at IS NULL),
              (SELECT COUNT(*) FROM mock_guest_notice WHERE notice_kind='room-change'),
              (SELECT COUNT(*) FROM mock_guest_notice WHERE notice_kind='room-change' AND reservation_id='A'
                  AND room_id='1205' AND assignment_version=8 AND status='succeeded')
        """).split()

    services(compose, "demo")
    try:
        compose("demo", "up", "--build", "--wait", "frontend", "simulator", timeout=600)
        address = compose("demo", "port", "frontend", "3000").stdout.strip()
        assert address.startswith("127.0.0.1:")
        compose("demo", "exec", "-T", "simulator", "python", "-c", FAULT)
        until(lambda: sql("SELECT priority FROM arrival WHERE reservation_id='A'") == "urgent", 90)
        with sync_playwright() as api:
            browser = api.chromium.launch()
            page = browser.new_page(locale="ko-KR")
            def capture(name):
                if output := os.getenv("OPERATOR_CAPTURE"):
                    folder = Path(output)
                    folder.mkdir(parents=True, exist_ok=True)
                    page.screenshot(path=folder / f"{name}.png", full_page=True)
                    (folder / f"{name}.aria").write_text(page.locator("body").aria_snapshot(), encoding="utf-8")

            writes = []
            page.on("request", lambda req: writes.append(req.url) if req.method == "PUT" else None)
            detail = f"http://{address}/properties/p1/arrivals/A"
            page.goto(detail)
            expect(page.get_by_text("긴급", exact=True).first).to_be_visible()
            page.get_by_role("link", name="객실 변경 확인").click()
            page.get_by_role("radio").check()
            page.get_by_role("button", name="승인 검토").click()
            dialog = page.get_by_role("dialog")
            expect(dialog).to_contain_text("이전 1203호")
            expect(dialog).to_contain_text("새 1205")
            until(lambda: effects() == ["0", "0", "1", "0", "0", "0"], 60)
            capture("dialog-taken" if taken else "dialog")
            assert not writes
            if taken:
                pms = """
import json, os, sys, urllib.request
payload = dict(service="pms", action=sys.argv[1], details=json.loads(sys.argv[2]))
token = json.loads(os.environ["E2E_TOKENS"])["worker"]
request = urllib.request.Request("http://127.0.0.1:8101/__control", json.dumps(payload).encode(),
                                 {"Content-Type":"application/json", "Authorization":"Bearer " + token})
with urllib.request.urlopen(request, timeout=5) as response:
    print(json.load(response)["eventId"])
"""
                def control(action, reservation, **extra):
                    details = dict(propertyId="p1", reservationId=reservation, expectedReservationVersion=12, **extra)
                    compose("demo", "exec", "-T", "simulator", "python", "-c", pms, action, json.dumps(details))

                control("change-assignment", "R001", roomId="1205")
                with page.expect_response(lambda res: res.url.endswith("/approval")) as conflict:
                    dialog.get_by_role("button", name="승인", exact=True).click()
                assert conflict.value.status == 409
                expect(page.get_by_text("이 제안은 더 이상 유효하지 않습니다.", exact=True)).to_be_visible()
                assert effects() == ["0", "0", "1", "0", "0", "0"]
                capture("conflict")
                control("cancel-reservation", "A")
                until(lambda: summary(compose, "demo")["total"] == 1, 90)
                page.goto(detail)
                expect(page.get_by_role("heading", name="대상 없음", exact=True)).to_be_visible()
                expect(page.get_by_role("button", name="입실 준비 재검사")).to_have_count(0)
                capture("cancelled")
                assert writes == [conflict.value.url]
                assert effects() == ["0", "0", "1", "0", "0", "0"]
                browser.close()
                return
            with page.expect_response(lambda res: res.url.endswith("/approval") and res.request.method == "PUT") as response:
                dialog.get_by_role("button", name="승인", exact=True).click()
            assert response.value.status == 201
            expect(page.get_by_role("heading", name="준비 완료", exact=True)).to_be_visible(timeout=60000)
            capture("ready")
            assert writes == [response.value.url]
            assert effects() == ["1"] * 6
            page.goto(detail)
            with page.expect_response(lambda res: res.request.method == "POST" and "/api/v1/" in res.url) as check:
                page.get_by_role("button", name="입실 준비 재검사").click()
            assert check.value.status == 201, check.value.text()
            expect(page.get_by_text("재검사 완료", exact=True)).to_be_visible(timeout=30000)
            capture("rechecked")
            assert effects() == ["1"] * 6
            browser.close()
    finally:
        compose("demo", "down", "--volumes", timeout=90)
