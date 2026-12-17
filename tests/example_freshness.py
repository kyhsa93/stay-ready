"""SC-01·11 최초 관측 수명 이후 양 지점의 가상 원본 갱신."""
import time
from datetime import datetime

import os

import pytest

from tests.compose_startup import run, services

pytestmark = pytest.mark.skipif(os.getenv("RUN_PROFILE_CHECK") != "1", reason="격리 Compose 실행 선택 필요")


def start(run):
    run("", "up", "--build", "--wait", timeout=600)
    address = run("", "port", "frontend", "3000").stdout.strip()
    assert address.startswith("127.0.0.1:")
    return f"http://{address}"


def test_example_freshness(run):
    from playwright.sync_api import sync_playwright

    services(run, "")
    try:
        with sync_playwright() as pw:
            def snapshot():
                api = pw.request.new_context(base_url=origin)
                observations = {}
                for prop, rooms in (("p1", ("1203", "1205")), ("p2", ("801", "802"))):
                    base = f"/api/v1/properties/{prop}"
                    summary = api.get(base + "/readiness-summary").json()
                    assert summary["ready"] >= 1 and summary["notReady"] >= 1
                    for room, expected in zip(rooms, ("ready", "not-ready"), strict=True):
                        item = api.get(base + "/arrivals/SAMPLE-" + room).json()
                        assert item["roomId"] == room
                        assert item["readiness"] == expected
                        assert "expired" not in item["reasonCodes"]
                        if expected == "not-ready":
                            assert "cleaning-incomplete" in item["reasonCodes"]
                        observations[room] = datetime.fromisoformat(item["lastCheckedAt"].replace("Z", "+00:00"))
                api.dispose()
                return observations

            origin = start(run)
            first = snapshot()
            time.sleep(125)
            later = snapshot()
            assert all(later[room] > first[room] for room in first)
            run("", "down", timeout=90)
            origin = start(run)
            restored = snapshot()
            assert all(restored[room] >= later[room] for room in later)
    finally:
        run("", "down", "--volumes", timeout=90)
