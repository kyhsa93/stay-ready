"""SC-01·02·06·11·39·40의 격리 모드별 운영 화면 및 원장 대조."""

import json
import os
from pathlib import Path

import pytest

from tests.compose_startup import run, services, summary, until


@pytest.mark.skipif(
    os.getenv("RUN_PROFILE_CHECK") != "1", reason="실제 Compose 선택 필요"
)
def test_profiles_live(run):
    from playwright.sync_api import expect, sync_playwright

    settings = dict(
        E2E_CLOCK="2026-12-16T15:30:00+09:00",
        SIM_ROOM_COUNT="3",
        EVENT_MAX_COUNT="2",
        EVENT_TYPE_WEIGHTS="0,1,0,0",
        EVENT_INTERVAL_MIN_SECONDS="2",
        EVENT_INTERVAL_MAX_SECONDS="2",
        WEBHOOK_DUPLICATE_PROBABILITY="1",
        WEBHOOK_DELAY_PROBABILITY="0",
    )

    def compose(mode, *args, **kwargs):
        return run(mode, *args, bad=settings, **kwargs)

    def sql(statement):
        return compose(
            mode,
            "exec",
            "-T",
            "database",
            "sh",
            "-c",
            'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
            "test",
            statement,
        ).stdout.strip()

    def count(table, where):
        return int(sql(f"SELECT COUNT(*) FROM {table} WHERE {where}"))

    def capture(name):
        if output := os.getenv("PROFILE_CAPTURE"):
            folder = Path(output)
            folder.mkdir(parents=True, exist_ok=True)
            page.screenshot(path=folder / f"{name}.png", full_page=True)
            (folder / f"{name}.aria").write_text(
                page.locator("body").aria_snapshot(), encoding="utf-8"
            )

    plans = []
    for mode in ("", "demo", "random", "chaos"):
        config = services(compose, mode)
        if mode:
            urls = json.loads(config["simulator"]["environment"]["E2E_URLS"])
            assert set(urls.values()) == {"http://backend:8080"} | {
                f"http://simulator:{port}" for port in range(8101, 8105)
            }
        try:
            compose(mode, "up", "--build", "--wait", timeout=600)
            address = compose(mode, "port", "frontend", "3000").stdout.strip()
            assert address.startswith("127.0.0.1:")
            with sync_playwright() as api:
                browser = api.chromium.launch()
                page = browser.new_page(locale="ko-KR")
                url = f"http://{address}/properties/p1/arrivals"
                if not mode:
                    page.goto(f"http://{address}/")
                    expect(page.locator("main")).to_be_visible()
                    verify_examples(page, address, sql, capture)
                    print("기본 지점별 당일 예제 확인", flush=True)
                    browser.close()
                    continue
                if mode == "demo":
                    until(lambda: summary(compose, mode)["urgent"] == 1, 90)
                    assert (
                        count(
                            "mock_room_condition", "room_id='1203' AND out_of_service=1"
                        )
                        == 1
                    )
                    assert count("event_inbox", "producer='housekeeping'") == 1
                    compose(mode, "restart", "event-generator", timeout=60)
                    until(
                        lambda: '"eventId": null'
                        in compose(mode, "logs", "event-generator").stdout,
                        45,
                    )
                    assert count("event_outbox", "producer='housekeeping'") == 1
                    page.goto(url + "/A")
                    page.get_by_role("link", name="객실 변경 확인").click()
                    page.get_by_role("radio").check()
                    page.get_by_role("button", name="승인 검토").click()
                    assert count("proposal_approval", "1") == 0
                    assert count("mock_guest_notice", "notice_kind<>'initial'") == 0
                    page.get_by_role("dialog").get_by_role(
                        "button", name="승인", exact=True
                    ).click()
                    expect(
                        page.get_by_role("heading", name="준비 완료", exact=True)
                    ).to_be_visible(timeout=90000)
                    assert count("mock_guest_notice", "notice_kind<>'initial'") == 1
                    assert (
                        count(
                            "mock_guest_notice",
                            "reservation_id='A' AND room_id='1205' AND assignment_version=8 AND status='succeeded'",
                        )
                        == 1
                    )
                    assert (
                        count(
                            "mock_access_grant",
                            "room_id='1203' AND revoked_at IS NOT NULL",
                        )
                        == 1
                    )
                    print(
                        "demo 재시작 고장 1건, 승인 후 준비 완료와 안내 1건", flush=True
                    )
                else:
                    until(lambda: summary(compose, mode)["total"] == 0, 90)
                    raw = compose(
                        mode, "logs", "--no-log-prefix", "event-generator"
                    ).stdout
                    rows = [
                        json.loads(line)
                        for line in raw.splitlines()
                        if line.startswith("{")
                    ]
                    plans.append(
                        [
                            (r["sequence"], r["target"], r["scheduledAt"])
                            for r in rows
                            if r["kind"] == "plan"
                        ]
                    )
                    assert len(plans[-1]) == 2
                    assert count("mock_reservation", "status='cancelled'") == 2
                    assert count("event_inbox", "producer='pms'") == 2
                    attempts = 2 if mode == "chaos" else 1
                    assert (
                        count(
                            "event_outbox",
                            f"producer='pms' AND delivery_attempts={attempts}",
                        )
                        == 2
                    )
                    page.goto(url)
                    expect(page.get_by_role("link", name="긴급 0건")).to_be_visible()
                    expect(
                        page.get_by_text("조건에 맞는 예약이 없습니다")
                    ).to_be_visible()
                    expect(page.get_by_role("listitem")).to_have_count(0)
                    assert count("mock_guest_notice", "notice_kind<>'initial'") == 0
                    print(mode, plans[-1], attempts * 2, flush=True)
                capture(mode)
                browser.close()
        finally:
            compose(mode, "down", "--volumes", timeout=120)
    assert plans[0] == plans[1]


@pytest.mark.skipif(os.getenv("RUN_DEFAULT_SEED") != "1", reason="기본 DB 최초 기동")
def test_default_seed(run):
    services(run, "")

    def sql(statement):
        return run(
            "",
            "exec",
            "-T",
            "database",
            "sh",
            "-c",
            'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
            "test",
            statement,
        ).stdout.strip()

    try:
        run("", "up", "--wait", "database", timeout=180)
        rows = sql(
            "SELECT property_id,readiness FROM arrival "
            "WHERE check_in_date=DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR) "
            "AND reservation_status='confirmed' AND room_id IS NOT NULL"
        )
        assert {
            f"{p}\t{r}" for p in ("p1", "p2") for r in ("ready", "not-ready")
        } <= set(rows.splitlines())
        assert sql("SELECT COUNT(*) FROM event_outbox") == "0"
        sql("UPDATE arrival SET row_version=row_version+5 WHERE property_id='p1'")
        query = "SELECT * FROM arrival ORDER BY property_id,reservation_id"
        before = sql(query)
        run("", "down", timeout=90)
        run("", "up", "--wait", "database", timeout=180)
        assert sql(query) == before
    finally:
        run("", "down", "--volumes", timeout=90)


def verify_examples(page, address, sql, capture):
    from playwright.sync_api import expect

    def api(path):
        response = page.request.get(f"http://{address}/api/v1/properties{path}")
        assert response.ok, response.status
        return response.json()

    properties = {p["id"]: p["name"] for p in api("")["items"]}
    labels = {"ready": "준비 완료", "not-ready": "미준비"}
    day = sql("SELECT DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR)")
    for prop in ("p1", "p2"):
        page.goto(f"http://{address}/")
        page.get_by_role("link").filter(has_text=properties[prop]).click()
        panel = page.get_by_role("region", name="입실 준비 현황")
        listing = page.get_by_role("region", name="오늘의 입실 예약")
        query = (
            "SELECT reservation_id,room_id,readiness FROM arrival "
            f"WHERE property_id='{prop}' AND check_in_date='{day}' AND reservation_status='confirmed'"
        )
        expected = set()

        def consistent():
            rows = {tuple(line.split("\t")) for line in sql(query).splitlines()}
            summary = api(f"/{prop}/readiness-summary")
            items = api(f"/{prop}/arrivals")["items"]
            assert summary["localDate"] == day
            if not (len(rows) == len(items) == summary["total"] == 20):
                return False
            assert {row[2] for row in rows} == set(labels)
            assert summary["notReady"] == summary["total"] - summary["ready"]
            if summary["ready"] != sum(r[2] == "ready" for r in rows):
                return False
            if {(i["reservationId"], i["roomId"], i["readiness"]) for i in items} != rows:
                return False
            for label, key in (("전체", "total"), ("준비 완료", "ready"), ("미준비", "notReady")):
                if not panel.get_by_text(f"{label} {summary[key]}건", exact=True).is_visible():
                    return False
            visible = listing.get_by_role("listitem").all_inner_texts()
            if len(visible) != len(rows):
                return False
            reasons = {i["reservationId"]: i["reasonCodes"] for i in items}
            labels_by_reason = {
                "out-of-service": "객실 사용 불가",
                "cleaning-incomplete": "청소 미완료",
                "inspection-incomplete": "검수 미완료",
                "grant-missing": "현재 권한 누락",
                "no-eligible-room": "배정 가능한 대체 객실 없음",
            }
            for rid, room, status in rows:
                text = next((row for row in visible if f"예약 {rid}" in row), "")
                if f"{room}호" not in text or labels[status] not in text:
                    return False
                if status == "not-ready":
                    if not reasons[rid] or any(
                        code not in labels_by_reason or labels_by_reason[code] not in text for code in reasons[rid]
                    ):
                        return False
                    assert all(code not in text for code in reasons[rid])
            expected.update(rows)
            return True

        until(consistent, 25)
        capture("default-" + prop)
        def check_detail(slot):
            live = sql(query + f" AND SUBSTRING_INDEX(reservation_id,'-',2)='{slot}'")
            if len(live.splitlines()) != 1:
                return False
            rid, room, status = live.split("\t")
            link = page.get_by_role("link", name=f"예약 {rid} 상세 보기", exact=True)
            expect(listing).to_be_visible()
            if not link.is_visible():
                page.reload()
                return False
            link.click()
            info = page.get_by_role("region", name="입실 정보")
            expect(info).to_be_visible()
            current = sql(query + f" AND reservation_id='{rid}'")
            if current != live:
                page.go_back()
                return False
            detail = api(f"/{prop}/arrivals/{rid}")
            if sql(query + f" AND reservation_id='{rid}'") != live:
                page.go_back()
                return False
            assert (detail["reservationId"], detail["roomId"], detail["readiness"]) == (rid, room, status)
            expect(info.get_by_role("heading", name=f"예약 {rid} · {room}호")).to_be_visible()
            expect(info.get_by_text(labels[status], exact=True)).to_be_visible()
            capture(f"default-{prop}-{status}")
            page.go_back()
            return True

        slots = {"-".join(rid.split("-")[:2]) for rid, _, _ in expected}
        assert len(slots) == 20
        for slot in sorted(slots):
            until(lambda: check_detail(slot), 25)


@pytest.mark.skipif(os.getenv("RUN_DEFAULT_SEED") != "1", reason="서울 자정 검증")
@pytest.mark.parametrize(
    "utc,day",
    [("2026-12-31 14:59:59", "2026-12-31"), ("2026-12-31 15:00:00", "2027-01-01")],
)
def test_seed_date(run, utc, day):
    services(run, "demo")
    try:
        run("demo", "up", "--wait", "database", timeout=180)
        examples = (
            Path(__file__).resolve().parents[1] / "database/examples.sql"
        ).read_text()
        statement = (
            f"SET time_zone='+00:00'; SET timestamp=UNIX_TIMESTAMP('{utc}'); "
            "INSERT INTO property (property_id, name, time_zone) VALUES ('p2', 'Busan', 'Asia/Seoul'); "
            + examples
            + """
SELECT DISTINCT check_in_date,DATE(check_in_at+INTERVAL 9 HOUR) FROM arrival;
"""
        )
        result = run(
            "demo",
            "exec",
            "-T",
            "database",
            "sh",
            "-c",
            'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
            "test",
            statement,
        ).stdout.strip()
        assert result == f"{day}\t{day}"
    finally:
        run("demo", "down", "--volumes", timeout=90)
