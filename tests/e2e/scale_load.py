"""SC-01~07·57 격리 서버의 누적 예약 부하 측정."""

import json
import math
import os
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import pytest
import requests

from test_change_recovery import approve
from test_virtual_load import P
from test_webhooks import CASES, envelope, seed_arrival, send

DAYS = int(os.getenv("SCALE_DAYS", "10"))


@pytest.fixture(scope="module")
def samples():
    yield_rows = []
    yield yield_rows
    Path(os.environ["SCALE_REPORT"]).write_text(json.dumps(yield_rows, indent=2))


def snapshot(env):
    return {
        r["Variable_name"].lower(): int(r["Value"])
        for r in env.sql(
            "SHOW GLOBAL STATUS WHERE Variable_name IN ('Questions','Innodb_row_lock_time')"
        )
    }


def populate(env, size):
    assert DAYS in (1, 10)
    seed_arrival(env)
    env.sql("UPDATE mock_room_condition SET out_of_service=0")
    env.sql(
        "INSERT INTO arrival(property_id,reservation_id,reservation_version,assignment_version,"
        "room_id,required_room_grade,check_in_at,check_in_date,check_out_date,"
        "reservation_status,readiness,priority) "
        "WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n+1<%s) "
        "SELECT /*+ SET_VAR(cte_max_recursion_depth=100000) */ "
        "'p1',CONCAT('Z-',n),1,1,CONCAT('room-',n),'A','2026-12-16 07:00:00' - INTERVAL MOD(n,%s) DAY,"
        "'2026-12-16' - INTERVAL MOD(n,%s) DAY,'2026-12-18' - INTERVAL MOD(n,%s) DAY,'confirmed','ready','normal' FROM ids",
        (size, DAYS, DAYS, DAYS),
    )
    assert env.sql("SELECT COUNT(*) n FROM arrival") == [{"n": size}]


@pytest.mark.parametrize("size", [1000, 10000, 100000])
@pytest.mark.parametrize("iteration", range(4))
def test_scale(env, samples, size, iteration):
    env.variables.update(MYSQL_POOL_MAX_SIZE="2", MYSQL_POOL_MIN_IDLE="2")
    populate(env, size)

    def count(query):
        return env.sql("SELECT COUNT(*) n FROM " + query)[0]["n"]

    def measure(action, call, allowed, finished, n=8):
        def timed(i):
            start = time.monotonic()
            try:
                code = call(i).status_code
            except requests.RequestException as error:
                print(action, type(error).__name__, flush=True)
                code = 599
            return 1000 * (time.monotonic() - start), code

        before = snapshot(env)
        with ThreadPoolExecutor(8) as pool:
            start = time.monotonic()
            results = list(pool.map(timed, range(n)))
            elapsed = time.monotonic() - start
        codes = [code for _, code in results]
        assert set(codes) <= allowed, {code: codes.count(code) for code in set(codes)}
        if action == "approval":
            assert codes.count(201) == 1
        try:
            env.until(finished, timeout=60)
        except AssertionError:
            print(
                action,
                "완료 대기 초과",
                codes,
                env.sql("SELECT stage,blocked_reason FROM change_case"),
                env.sql(
                    "SELECT kind,status,COUNT(*) n FROM operation GROUP BY kind,status"
                ),
                env.sql(
                    "SELECT trigger_kind,status,COUNT(*) n FROM readiness_check GROUP BY trigger_kind,status"
                ),
                count("proposal_approval"),
                count("mock_guest_notice WHERE notice_kind='room-change'"),
                flush=True,
            )
            raise
        complete = time.monotonic() - start
        after = snapshot(env)
        durations = sorted(ms for ms, _ in results)
        row = dict(
            size=size,
            days=DAYS,
            round=iteration,
            action=action,
            count=n,
            warmup=8,
            errors=sum(c not in allowed for c in codes),
            throughput=n / elapsed,
            p95=durations[math.ceil(0.95 * n) - 1],
            p99=durations[math.ceil(0.99 * n) - 1],
            complete_ms=complete * 1000,
            sql=after["questions"] - before["questions"],
            lock_ms=after["innodb_row_lock_time"] - before["innodb_row_lock_time"],
            notices=count("mock_guest_notice WHERE notice_kind='room-change'"),
            approvals=count("proposal_approval"),
        )
        print(json.dumps(row), flush=True)
        assert row["notices"] == row["approvals"] == int(action == "approval")
        if iteration:
            samples.append(row)

    def listing(_):
        return env.request("app", "GET", P + "/arrivals")

    for i in range(8):
        assert listing(i).status_code == 200
    measure("list", listing, {200}, lambda: True, 64)
    measure(
        "check",
        lambda i: env.request(
            "app",
            "POST",
            P + "/arrivals/A/readiness-checks",
            headers={"Idempotency-Key": f"scale-{i}"},
        ),
        {201},
        lambda: count(
            "readiness_check WHERE trigger_kind='manual' AND status IN ('completed','superseded')"
        )
        == 8,
    )
    env.sql(
        "UPDATE mock_room_condition SET out_of_service=1,source_version=9 WHERE room_id='1203'"
    )
    body = dict(envelope(CASES[3]), sourceVersion=9)
    measure(
        "event",
        lambda _: send(env, body),
        {202},
        lambda: count(
            "subscriber_receipt WHERE producer='housekeeping' AND event_id='e1'"
        )
        == 2
        and count("room_proposal WHERE status='pending'") == 1,
    )
    (proposal,) = env.sql(
        "SELECT change_id,proposal_id FROM room_proposal WHERE status='pending'"
    )
    path = P + "/room-changes/{change_id}/proposals/{proposal_id}/approval".format(
        **proposal
    )
    measure(
        "approval",
        lambda _: approve(env, path),
        {200, 201},
        lambda: count("change_case WHERE stage='completed'") == 1,
    )
    assert env.sql(
        "SELECT room_id FROM mock_guest_notice WHERE notice_kind='room-change'"
    ) == [{"room_id": "1205"}]
