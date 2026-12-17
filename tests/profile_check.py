"""SC-02·06·11·39·40의 격리 모드별 운영 화면 및 원장 대조."""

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
                    assert count("arrival", "1") == 0
                    print("기본 화면 및 예약 0건 확인", flush=True)
                    capture("default")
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
