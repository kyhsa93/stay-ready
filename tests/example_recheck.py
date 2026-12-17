"""SC-30 기본 예제의 수동 재검사 접수와 종료."""
from uuid import uuid4

import os
from datetime import datetime

import pytest

from tests.compose_startup import run, services, until

pytestmark = pytest.mark.skipif(os.getenv("RUN_PROFILE_CHECK") != "1", reason="격리 Compose 실행 선택 필요")


def start(run):
    run("", "up", "--build", "--wait", timeout=600)
    address = run("", "port", "frontend", "3000").stdout.strip()
    assert address.startswith("127.0.0.1:")
    return f"http://{address}"


def test_example_recheck(run):
    from playwright.sync_api import sync_playwright

    services(run, "")
    path = "/api/v1/properties/p1"
    target = path + "/arrivals/SAMPLE-1203/readiness-checks"
    try:
        with sync_playwright() as pw:
            origin = start(run)
            api = pw.request.new_context(base_url=origin)
            headers = {"Origin": origin, "Idempotency-Key": str(uuid4())}

            def between_batches():
                summary = api.get(path + "/readiness-summary")
                assert summary.ok
                now = datetime.fromisoformat(summary.json()["asOf"].replace("Z", "+00:00"))
                return 5 <= now.second <= 40

            until(between_batches, 40)
            first = api.post(target, headers=headers)
            assert first.status == 201
            check = first.json()["id"]
            location = path + "/reservations/SAMPLE-1203/readiness-checks/" + check
            assert first.headers["location"] == location

            def replay():
                again = api.post(target, headers=headers)
                assert again.status == 200
                assert again.headers["location"] == location
                assert again.json()["id"] == check

            def completed():
                result = api.get(location)
                assert result.status == 200
                body = result.json()
                assert body["id"] == check
                if body["status"] == "pending":
                    return False
                assert body["status"] == "completed"
                assert body["readiness"] == "ready"
                return True

            replay()
            until(completed, 45)
            run("", "down", timeout=90)
            origin = start(run)
            api = pw.request.new_context(base_url=origin)
            headers["Origin"] = origin
            replay()
            assert completed()
    finally:
        run("", "down", "--volumes", timeout=90)
