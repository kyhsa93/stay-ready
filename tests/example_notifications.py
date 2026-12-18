"""SC-58 일반 Compose의 외부 이벤트 7종 → 웹훅 → 알림 센터."""
import os
import re

import pytest

from tests.compose_startup import run, services, until

pytestmark = pytest.mark.skipif(os.getenv("RUN_PROFILE_CHECK") != "1", reason="격리 Compose 실행 선택 필요")


EVENTS = {"RoomConditionChanged", "ReservationChanged", "ReservationCancelled",
          "AssignmentChanged", "AccessGrantPrepared", "AccessGrantRevoked", "GuestNoticeDispatched"}
PROTECTED = {"1203", "1205", "1207", "1209", "801", "802"}


def test_live_notifications(run):
    from playwright.sync_api import expect, sync_playwright

    services(run, "")

    def sql(query):
        return run("", "exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                   "test", query).stdout.strip()

    def active():
        return all(sql(f"SELECT property_id,COUNT(*) FROM {table} WHERE {field}='confirmed' GROUP BY 1 ORDER BY 1")
                   == "p1\t20\np2\t20" for table, field in
                   (("arrival", "reservation_status"), ("mock_reservation", "status")))

    def verify_cycle(page, prop):
        base = f"{origin}/api/v1/properties/{prop}"
        response = page.request.get(base + "/notifications")
        assert response.ok
        items = response.json()["items"]
        assert len(items) <= 30
        assert len({(item["producer"], item["eventId"]) for item in items}) == len(items)
        live_types = set()
        for item in items:
            if (prop == "p1" and item["producer"] == "access" and item["eventType"] == "AccessGrantRevoked"
                    and item.get("reservationId") == "SAMPLE-1207" and item.get("roomId") == "1207"):
                continue
            live_types.add(item["eventType"])
            assert item.get("roomId") not in PROTECTED
            assert item.get("reservationId") not in {"SAMPLE-" + room for room in PROTECTED}
        assert live_types == EVENTS
        page.goto(f"{origin}/properties/{prop}/arrivals")
        page.get_by_role("button", name=re.compile("알림")).first.click()
        dialog = page.get_by_role("dialog", name=re.compile("알림"))
        for label in ("청소 필요", "검수 필요", "청소·검수 완료", "객실 사용 불가", "예약 변경",
                      "예약 취소", "객실 배정 변경", "출입 권한 발급", "출입 권한 회수", "고객 안내 발송"):
            expect(dialog).to_contain_text(label)
        assert len(page.request.get(base + "/arrivals").json()["items"]) == 20

    def verify_sources():
        for query in (
            """SELECT DISTINCT property_id FROM event_outbox o JOIN event_inbox i
               USING(property_id,producer,event_id,event_type)
               WHERE o.envelope_json->>'$.sourceVersion'=i.envelope_json->>'$.sourceVersion'
               AND i.producer IN ('pms','housekeeping','access','messaging')
               AND o.envelope_json->>'$.sourceId'=i.envelope_json->>'$.sourceId'
               AND COALESCE(i.envelope_json->>'$.data.reservationId','') <> 'SAMPLE-1207'
               GROUP BY property_id HAVING COUNT(DISTINCT event_type)=7""",
            """SELECT DISTINCT f.property_id FROM event_inbox f JOIN event_inbox r
               ON f.property_id=r.property_id AND f.producer=r.producer
               AND f.envelope_json->>'$.data.roomId'=r.envelope_json->>'$.data.roomId'
               WHERE f.producer='housekeeping' AND f.envelope_json->>'$.data.outOfService'='true'
               AND r.envelope_json->>'$.data.outOfService'='false'
               AND r.envelope_json->>'$.sourceVersion'+0>f.envelope_json->>'$.sourceVersion'+0""",
            """SELECT DISTINCT m.property_id FROM mock_reservation m JOIN mock_assignment a
               USING(property_id,reservation_id) JOIN mock_access_grant g
               USING(property_id,reservation_id,room_id,assignment_version) JOIN mock_guest_notice n
               USING(property_id,reservation_id,room_id,assignment_version)
               WHERE m.assignment_version>1 AND g.revoked_at IS NULL AND n.status='succeeded'
               AND EXISTS (SELECT 1 FROM mock_access_grant old WHERE old.property_id=m.property_id
               AND old.reservation_id=m.reservation_id AND old.room_id<>a.room_id AND old.revoked_at IS NOT NULL)
               GROUP BY m.property_id HAVING COUNT(DISTINCT m.reservation_id)>=2""",
            """SELECT DISTINCT c.property_id FROM mock_reservation c JOIN mock_reservation fresh
               ON c.property_id=fresh.property_id AND fresh.reservation_id LIKE CONCAT(c.reservation_id,'-%')
               WHERE c.status='cancelled' AND fresh.status='confirmed'
               AND NOT EXISTS (SELECT 1 FROM mock_access_grant g WHERE g.property_id=c.property_id
               AND g.reservation_id=c.reservation_id AND g.revoked_at IS NULL)""",
        ):
            assert sql(query + " ORDER BY 1") == "p1\np2", query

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
        until(active, 30)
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
                assert item["roomId"] not in PROTECTED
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
            until(lambda: sql("SELECT COUNT(DISTINCT property_id) FROM event_inbox "
                              "WHERE event_type='ReservationCancelled'") == "2", 115)
            until(active, 30)
            verify_sources()
            for prop in ("p1", "p2"):
                verify_cycle(page, prop)
            browser.close()
        run("", "down", timeout=90)
        run("", "up", "--wait", timeout=300)
        until(active, 30)
    finally:
        run("", "down", "--volumes", timeout=90)
