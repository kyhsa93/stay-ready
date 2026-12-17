"""SC-01~07 준비 검사 구독만 활성 상태에서 다른 작업의 SQL 호출과 이벤트 완료 지연."""

import json
import math
import os
import time
from collections import Counter

import pymysql
import pytest

from test_webhooks import CASES, envelope, send


def poll_counts(env):
    rows = env.sql(
        "SELECT DIGEST_TEXT AS statement_text, COUNT_STAR AS executions "
        "FROM performance_schema.events_statements_summary_by_digest "
        "WHERE SCHEMA_NAME=DATABASE() AND DIGEST_TEXT IS NOT NULL"
    )
    queries = Counter()
    for row in rows:
        sql = " ".join(row["statement_text"].replace("`", "").lower().split())
        if not sql.startswith("select"):
            continue
        for group, table, marker in [
            ("readiness", "event_inbox", "subscriber_receipt"),
            ("relay", "event_outbox", "delivered_at"),
            ("check", "readiness_check", "trigger_kind"),
            ("operation", "operation", "status in"),
            ("batch", "scheduled_property_check", "order by"),
        ]:
            if f" from {table} " in sql and marker in sql:
                queries[group] += row["executions"]
                break
    return queries


@pytest.mark.skipif(os.getenv("RUN_SLOT_LOAD") != "1", reason="단일 활성 구독자 실험")
def test_single_active_subscription(env):
    env.control("app", "pause-subscriber", subscriber="room-change")
    with pymysql.connect(**env.config, autocommit=True) as connection, connection.cursor() as cursor:
        def deliver(number):
            event = dict(envelope(CASES[3]), eventId=f"load-{number}", sourceVersion=number + 8)
            started = time.monotonic()
            assert send(env, event).status_code == 202
            while True:
                cursor.execute(
                    "SELECT subscriber FROM subscriber_receipt WHERE producer='housekeeping' AND event_id=%s",
                    (event["eventId"],),
                )
                elapsed = time.monotonic() - started
                if cursor.fetchall() == (("readiness",),):
                    return elapsed * 1000
                assert elapsed < 10, event["eventId"]
                time.sleep(0.005)

        for i in range(8):
            deliver(i)
        before = poll_counts(env)
        start = time.monotonic()
        durations = sorted(deliver(i) for i in range(8, 68))
        seconds = time.monotonic() - start
        counts = poll_counts(env) - before
    assert env.sql("SELECT COUNT(*) AS n FROM subscriber_receipt") == [{"n": 68}]
    assert env.sql("SELECT COUNT(*) AS n FROM operation") == [{"n": 0}]
    print("SLOT_LOAD", json.dumps({
        "samples": len(durations),
        "elapsed_s": round(seconds, 3),
        "p95_ms": round(durations[math.ceil(len(durations) * .95) - 1], 2),
        "queries": dict(counts),
        "queries_per_s": {k: round(v / seconds, 2) for k, v in counts.items()},
    }, sort_keys=True))
    assert set(counts) == {"readiness", "relay", "check", "operation", "batch"}
    assert counts["readiness"] >= len(durations)
