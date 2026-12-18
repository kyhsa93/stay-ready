"""SC-58 일반 Compose의 모의 정비 변경 → 웹훅 → 알림 센터."""
import os
import re

import pytest

from tests.compose_startup import run, services, until

pytestmark = pytest.mark.skipif(os.getenv("RUN_PROFILE_CHECK") != "1", reason="격리 Compose 실행 선택 필요")


def test_live_notifications(run):
    from playwright.sync_api import expect, sync_playwright

    services(run, "")

    def sql(query):
        return run("", "exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                   "test", query).stdout.strip()

    def verify_seed():
        for table in ("arrival", "mock_reservation"):
            assert sql(f"SELECT property_id,COUNT(*) FROM {table} GROUP BY 1 ORDER BY 1") == "p1\t20\np2\t20"

    def received():
        return sql(
            """SELECT DISTINCT i.property_id FROM event_inbox i JOIN mock_room_condition c
               ON c.property_id=i.property_id AND c.room_id=i.envelope_json->>'$.data.roomId'
               AND c.source_version=i.envelope_json->>'$.sourceVersion'
               AND c.cleaned=(i.envelope_json->>'$.data.cleaned'='true')
               WHERE i.producer='housekeeping' AND i.event_type='RoomConditionChanged'
               AND c.room_id NOT IN ('1203','1205','1207','1209','801','802') ORDER BY 1"""
        ) == "p1\np2"

    try:
        run("", "up", "--build", "--wait", timeout=600)
        verify_seed()
        until(received, 45)
        address = run("", "port", "frontend", "3000").stdout.strip()
        origin = f"http://{address}"
        path = "/api/v1/properties/p1/notifications"
        with sync_playwright() as pw:
            browser = pw.chromium.launch()
            page = browser.new_page(viewport={"width": 390, "height": 844}, locale="ko-KR")
            response = page.request.get(origin + path)
            assert response.ok
            items = response.json()["items"]
            events = [item for item in items if item["producer"] == "housekeeping"]
            assert events
            for item in events:
                assert item["eventType"] == "RoomConditionChanged"
                assert item["roomId"] not in {"1203", "1205", "1207", "1209", "801", "802"}
            page.goto(origin + "/properties/p1/arrivals")
            bell = page.get_by_role("button", name=re.compile("알림")).first
            expect(bell).to_have_accessible_name(re.compile(r"[1-9]\d*"), timeout=15000)
            bell.focus()
            page.keyboard.press("Enter")
            dialog = page.get_by_role("dialog", name=re.compile("알림"))
            expect(dialog).to_contain_text(events[0]["roomId"])
            dialog.get_by_role("button", name=re.compile("모두 읽")).click()
            page.keyboard.press("Escape")
            expect(dialog).not_to_be_visible()
            expect(bell).to_be_focused()
            expect(bell).not_to_have_accessible_name(re.compile(r"[1-9]\d*"))
            expect(bell).to_have_accessible_name(re.compile(r"[1-9]\d*"), timeout=40000)
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
            browser.close()
        run("", "down", timeout=90)
        run("", "up", "--wait", timeout=300)
        verify_seed()
    finally:
        run("", "down", "--volumes", timeout=90)
