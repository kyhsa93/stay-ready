"""SC-02·11·30 기본 예제의 승인 보류, 승인, 이력, 수동 재검사, 재기동."""
import os
from datetime import datetime
from pathlib import Path

import pytest

from tests.compose_startup import run, services, until

pytestmark = pytest.mark.skipif(os.getenv("RUN_PROFILE_CHECK") != "1", reason="격리 Compose 실행 선택 필요")


def start(run):
    run("", "up", "--build", "--wait", timeout=600)
    address = run("", "port", "frontend", "3000").stdout.strip()
    assert address.startswith("127.0.0.1:")
    return f"http://{address}"


def test_example_approval(run):
    from playwright.sync_api import expect, sync_playwright

    services(run, "")

    def sql(query):
        return run(
            "", "exec", "-T", "database", "sh", "-c",
            'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
            "test", query,
        ).stdout.strip()

    def verify_ledger():
        assert sql("SELECT COUNT(*) FROM change_case WHERE reservation_id='SAMPLE-1207'") == "1"
        assert sql("SELECT COUNT(*) FROM proposal_approval") == "1"
        assert sql("SELECT room_id,status FROM mock_guest_notice WHERE reservation_id='SAMPLE-1207' AND notice_kind <> 'initial'") == new + "\tsucceeded"
        assert sql(
            "SELECT g.room_id FROM mock_access_grant g JOIN change_case c USING(property_id,reservation_id) "
            "WHERE c.reservation_id='SAMPLE-1207' AND revoked_at IS NOT NULL"
        ) == old
        assert sql(
            "SELECT g.room_id FROM mock_access_grant g JOIN change_case c USING(property_id,reservation_id) "
            "WHERE c.reservation_id='SAMPLE-1207' AND revoked_at IS NULL"
        ) == new

    try:
        origin = start(run)
        query = (
            "SELECT property_id,reservation_id,original_room_id,p.room_id,c.change_id,p.proposal_id "
            "FROM change_case c JOIN room_proposal p USING(change_id) WHERE c.reservation_id='SAMPLE-1207' AND p.status='pending'"
        )
        until(lambda: sql(query), 30)
        case = sql(query)
        assert case, "기본 예제에 승인 대기 후보 없음"
        prop, rid, old, new, change, proposal = case.split("\t")
        assert (prop, rid, old, new) == ("p1", "SAMPLE-1207", "1207", "1209")
        path = f"/properties/{prop}"
        detail = f"{path}/arrivals/{rid}"
        approval = f"/api/v1{path}/room-changes/{change}/proposals/{proposal}/approval"
        with sync_playwright() as pw:
            browser = pw.chromium.launch()
            page = browser.new_page(locale="ko-KR")
            def capture(name):
                if output := os.getenv("PROFILE_CAPTURE"):
                    folder = Path(output)
                    folder.mkdir(parents=True, exist_ok=True)
                    for width, height in [(360, 800), (390, 844), (768, 1024), (1280, 720), (1440, 900), (1920, 1080)]:
                        page.set_viewport_size({"width": width, "height": height})
                        target = folder / f"{name}-{width}x{height}"
                        page.screenshot(path=target.with_suffix(".png"), full_page=True)
                        target.with_suffix(".aria").write_text(page.locator("body").aria_snapshot(), encoding="utf-8")

            page.goto(origin + path + "/arrivals")
            page.get_by_label("우선순위").select_option("urgent")
            page.get_by_role("link", name=f"예약 {rid} 상세 보기", exact=True).click()
            page.get_by_role("link", name="객실 변경 확인").click()
            candidate = page.get_by_role("radio").first
            dialog = page.get_by_role("dialog")

            def review():
                candidate.check()
                page.get_by_role("button", name="승인 검토").click()
                expect(dialog).to_contain_text(old)
                expect(dialog).to_contain_text(new)

            review()
            capture("review")
            dialog.get_by_role("button", name="취소").click()
            expect(dialog).not_to_be_visible()
            assert page.request.get(origin + approval).status == 404
            assert sql("SELECT COUNT(*) FROM mock_assignment WHERE origin='approved'") == "0"
            assert sql("SELECT COUNT(*) FROM mock_guest_notice WHERE reservation_id='SAMPLE-1207' AND notice_kind <> 'initial'") == "0"
            review()
            dialog.get_by_role("button", name="승인", exact=True).click()
            expect(page.get_by_role("heading", name="준비 완료", exact=True)).to_be_visible(timeout=90000)
            capture("completed")
            page.goto(origin + detail)
            page.get_by_role("button", name="이력 보기").click()
            history = page.get_by_role("region", name="처리 이력")
            for stage in ("배정", "회수", "발급", "안내"):
                expect(history).to_contain_text(stage)
            expect(history).not_to_contain_text("재검증")
            capture("history")

            def between_batches():
                summary = page.request.get(origin + "/api/v1" + path + "/readiness-summary")
                assert summary.ok
                now = datetime.fromisoformat(summary.json()["asOf"].replace("Z", "+00:00"))
                return 5 <= now.second <= 40

            until(between_batches, 40)
            page.get_by_role("button", name="입실 준비 재검사").click()
            expect(page.get_by_text("재검사 완료", exact=True)).to_be_visible(timeout=45000)
            verify_ledger()
            browser.close()
            run("", "down", timeout=90)
            api = pw.request.new_context(base_url=start(run))
            assert api.get(approval).status == 200
            restored = api.get("/api/v1" + detail).json()
            assert restored["roomId"] == new and restored["readiness"] == "ready"
            verify_ledger()
    finally:
        run("", "down", "--volumes", timeout=90)
