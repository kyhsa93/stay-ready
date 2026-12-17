"""SC-01~07 실 HTTP·MySQL 부하와 JFR 표본."""

import json
import math
import os
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor

import pymysql
import pytest
import requests

from test_change_recovery import approve, proposed_change
from test_webhooks import seed_arrival

P = "/api/v1/properties/p1"


def jfr(env, command, *args):
    pid = subprocess.check_output(
        ["pgrep", "-P", str(env.process.pid), "-x", "java"], text=True
    ).strip()
    subprocess.run(["jcmd", pid, "JFR." + command, "name=load", *args], check=True)


def record(env, tmp_path, label, count, request, lock=None):
    file = tmp_path / (label + ".jfr")
    jfr(
        env,
        "start",
        "settings=profile",
        "jdk.VirtualThreadPinned#threshold=0ms",
        "jdk.ThreadPark#threshold=1ms",
    )

    def timed(index):
        start = time.monotonic()
        try:
            code = request(index).status_code
        except requests.Timeout:
            code = 599
        return time.monotonic() - start, code

    with pymysql.connect(**env.config) as db, ThreadPoolExecutor(8) as pool:
        if lock:
            db.cursor().execute("LOCK TABLES " + lock + " WRITE")
        start = time.monotonic()
        futures = [pool.submit(timed, i) for i in range(count)]
        if lock:
            env.until(
                lambda: any(
                    row["db"] == env.config["database"]
                    and "lock" in (row["State"] or "").lower()
                    and lock in (row["Info"] or "").lower()
                    for row in env.sql("SHOW FULL PROCESSLIST")
                ),
                timeout=4,
            )
            time.sleep(0.25)
            db.cursor().execute("UNLOCK TABLES")
        released = time.monotonic()
        values = [f.result() for f in futures]
        if label == "pms":
            env.until(
                lambda: len(
                    env.sql(
                        "SELECT check_id FROM readiness_check WHERE status IN ('completed','superseded')"
                    )
                )
                == count
            )
        end = time.monotonic()
    jfr(env, "stop", "filename=" + str(file))
    events = json.loads(
        subprocess.check_output(
            [
                "jfr",
                "print",
                "--json",
                "--stack-depth",
                "48",
                "--events",
                "jdk.VirtualThreadPinned,jdk.ThreadPark",
                str(file),
            ]
        )
    )["recording"]["events"]
    pins = [e for e in events if e["type"] == "jdk.VirtualThreadPinned"]
    waits = [
        e["values"]["duration"]
        for e in events
        if e["type"] == "jdk.ThreadPark"
        and "HikariPool" in str(e)
        and "getConnection" in str(e)
    ]
    if pins:
        print(
            label,
            [
                f["method"]["type"]["name"] + "." + f["method"]["name"]
                for f in pins[0]["values"]["stackTrace"]["frames"]
            ],
        )
    times = sorted(round(t * 1000, 1) for t, _ in values)
    codes = [code for _, code in values]
    print(
        "측정",
        label,
        count,
        round(count / (end - start), 2),
        times[math.ceil(0.95 * count) - 1],
        times[math.ceil(0.99 * count) - 1],
        sum(code >= 400 for code in codes),
        round((end - released) * 1000),
        len(pins),
        len(waits),
        round(sum(float(value[2:-1]) for value in waits) * 1000, 1),
        flush=True,
    )
    assert set(codes) <= {200, 201}, codes
    return codes


@pytest.mark.skipif(os.getenv("RUN_VIRTUAL_LOAD") != "1", reason="독립 부하 실행")
def test_virtual_load(env, tmp_path):
    env.variables.update(MYSQL_POOL_MAX_SIZE="2", MYSQL_POOL_MIN_IDLE="2")
    seed_arrival(env)
    env.sql("UPDATE mock_room_condition SET out_of_service=0")

    def get(_):
        return env.request("app", "GET", P + "/arrivals")

    for _ in range(8):
        assert get(0).status_code == 200
    n = int(os.getenv("LOAD_COUNT", "64"))
    record(env, tmp_path, "normal", n, get)
    record(env, tmp_path, "db", n, get, "arrival")

    def check(i):
        return env.request(
            "app",
            "POST",
            P + "/arrivals/A/readiness-checks",
            headers={"Idempotency-Key": "load-" + str(i)},
        )

    record(
        env,
        tmp_path,
        "pms",
        int(os.getenv("PMS_COUNT", "8")),
        check,
        "mock_reservation",
    )
    env.control("app", "drain-runnable-work")
    print(
        "검사", env.sql("SELECT status,COUNT(*) n FROM readiness_check GROUP BY status")
    )
    env.stop()
    env.process = None
    env.sql("UPDATE arrival SET check_generation=check_generation+16")
    env.sql(
        "INSERT INTO readiness_check (property_id,reservation_id,check_id,generation,trigger_kind,request_key,assignment_version,requested_at,status) "
        "WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<16) "
        "SELECT property_id,reservation_id,CONCAT('queue-',n),check_generation-16+n,'manual',CONCAT('queue-',n),assignment_version,NOW(),'pending' FROM arrival CROSS JOIN ids"
    )
    start = time.monotonic()
    env.start()
    print("재시작", round((time.monotonic() - start) * 1000))
    begin = time.monotonic()
    env.control("app", "drain-runnable-work")
    env.until(
        lambda: not env.sql(
            "SELECT check_id FROM readiness_check WHERE status='pending'"
        )
    )
    print(
        "적체",
        round((time.monotonic() - begin) * 1000),
        env.sql("SELECT status,COUNT(*) n FROM readiness_check GROUP BY status"),
    )
    assert (
        len(
            env.sql(
                "SELECT check_id FROM readiness_check WHERE request_key LIKE 'queue-%' AND status IN ('completed','superseded')"
            )
        )
        == 16
    )
    assert env.sql(
        "SELECT verdict FROM readiness_check WHERE request_key='queue-16'"
    ) == [dict(verdict="ready")]
    record(env, tmp_path, "restart", n, get)
    assert env.sql("SELECT reservation_version,assignment_version FROM arrival") == [
        dict(reservation_version=12, assignment_version=7)
    ]
    assert not env.sql(
        "SELECT * FROM mock_guest_notice WHERE notice_kind='room-change'"
    )


@pytest.mark.skipif(os.getenv("RUN_VIRTUAL_LOAD") != "1", reason="독립 부하 실행")
def test_approval_load(env, tmp_path):
    env.variables.update(MYSQL_POOL_MAX_SIZE="2", MYSQL_POOL_MIN_IDLE="2")
    _, path = proposed_change(env)
    codes = record(env, tmp_path, "race", 8, lambda _: approve(env, path))
    assert codes.count(201) == 1
    env.until(
        lambda: env.sql("SELECT change_id FROM change_case WHERE stage='completed'")
    )
    assert env.sql("SELECT room_id,assignment_version FROM arrival") == [
        dict(room_id="1205", assignment_version=8)
    ]
    assert env.sql(
        "SELECT room_id FROM mock_guest_notice WHERE notice_kind='room-change'"
    ) == [dict(room_id="1205")]
    assert len(env.sql("SELECT * FROM proposal_approval")) == 1
