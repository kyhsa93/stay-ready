"""SC-39·40·41의 실행 추적과 모의 DB 검산."""

import json
import os
import subprocess
import time
from importlib import import_module
from uuid import uuid4

import pytest

from tests.compose_simulation import compose
from tests.random_generation import Run


def test_generated_records():
    run = Run(EVENT_MAX_COUNT="1", MYSQL_PWD="private-pwd", E2E_TOKENS="private-token")
    run.advance(0, 1)
    start, = [r for r in run.logs if r["kind"] == "run"]
    plan, = [r for r in run.logs if r["kind"] == "plan"]
    commit, = [r for r in run.logs if r["kind"] == "committed"]
    assert start["runId"] and start["runId"] == plan["runId"] == commit["runId"]
    assert start["settings"]["SIM_SEED"] == "tc334"
    assert start["settings"]["E2E_CLOCK"] == "2026-12-16T15:30:00+09:00"
    assert plan["sequence"] == commit["sequence"] == 1
    assert commit["producer"] == "pms" and commit["eventId"] == "1"
    assert commit["sourceVersion"] == 13
    assert "private-" not in json.dumps(run.logs)


def test_trace_summary():
    summarize = import_module("simulator.trace").summarize
    records = [dict(kind="run", runId="r", settings={"SIM_SEED": "seed", "MYSQL_PWD": "private-pwd"})]
    for seq, producer in enumerate(("pms", "housekeeping"), 1):
        records.append(dict(kind="plan", sequence=seq, runId="r", producer=producer))
        records.append(dict(kind="committed", sequence=seq, runId="r", producer=producer,
                            eventId="same", sourceVersion=seq, body="private-body"))
    records.extend([
        dict(kind="plan", runId="other", sequence=3),
        dict(kind="plan", runId="r", sequence=3),
        dict(kind="skipped", runId="r", sequence=3),
    ])
    facts = {
        ("pms", "same"): dict(attempts=2, receivedAt="2026-12-16T06:00:02Z",
                              processed=["readiness", "room-change"], sourceVersion=1),
        ("housekeeping", "same"): dict(attempts=1, receivedAt=None, processed=[], sourceVersion=2),
    }
    report = summarize("r", records, facts, new_notices=1)
    assert report["runId"] == "r" and report["settings"]["SIM_SEED"] == "seed"
    assert "private-" not in json.dumps(report)
    assert {k: report[k] for k in ("generated", "committed", "attempts", "received", "processed",
                                   "failed", "waiting", "newNotices")} == dict(
        generated=3, committed=2, attempts=3, received=1, processed=2, failed=1, waiting=1, newNotices=1)
    assert [(r["sequence"], r["producer"], r["eventId"], r["sourceVersion"], r["attempts"])
            for r in report["events"]] == [(1, "pms", "same", 1, 2), (2, "housekeeping", "same", 2, 1)]
    with pytest.raises(ValueError):
        summarize("r", records, {**facts, ("pms", "same"): {**facts["pms", "same"], "sourceVersion": 99}},
                  new_notices=1)


@pytest.mark.skipif(os.getenv("RUN_SIM_TRACE") != "1", reason="격리 Compose 기동 선택")
def test_live_trace():
    project = "sr338-" + uuid4().hex[:12]

    def run(*args, timeout=30):
        return compose(project, "random", *args, timeout=timeout)

    def sql(query):
        return int(run("exec", "-T", "database", "sh", "-c",
                       'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"', "test", query))

    try:
        run("up", "--build", "-d", timeout=600)
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            raw = run("logs", "--no-log-prefix", "--no-color", "event-generator")
            rows = [json.loads(line) for line in raw.splitlines() if line.startswith("{")]
            committed = [r for r in rows if r["kind"] == "committed"]
            if len(committed) == 3:
                break
            time.sleep(1)
        else:
            pytest.fail("원본 커밋 3건이 필요합니다")
        start, = [r for r in rows if r["kind"] == "run"]
        assert start["settings"]["SIM_SEED"] == "tc329"
        assert all(r["runId"] == start["runId"] for r in committed)
        assert not any(s in raw for s in ("local-worker", "local-pms", "local-housekeeping", "Authorization"))
        for row in committed:
            producer, event = row["producer"], row["eventId"]
            assert producer in ("pms", "housekeeping") and event.isalnum()
            where = f" WHERE producer='{producer}' AND event_id='{event}'"
            while sql("SELECT COUNT(*) FROM subscriber_receipt" + where) == 0:
                if time.monotonic() > deadline:
                    pytest.fail("구독자 처리 확인 시간 초과")
                time.sleep(1)
        run("stop", "backend", timeout=90)
        report = json.loads(subprocess.run(
            ["docker", "compose", "-p", project, "--profile", "random", "exec", "-T", "simulator",
             "python", "-m", "simulator.trace"], input=raw, text=True, stdout=subprocess.PIPE,
            timeout=30, check=True).stdout)
        assert report["runId"] == start["runId"]
        assert report["generated"] == report["committed"] == len(report["events"]) == 3
        assert report["newNotices"] == sql(
            "SELECT COUNT(*) FROM mock_guest_notice WHERE notice_kind<>'initial' AND status='succeeded'")
        received = processed = attempts = 0
        for row in committed:
            producer, event = row["producer"], row["eventId"]
            assert producer in ("pms", "housekeeping") and event.isalnum()
            where = f" WHERE producer='{producer}' AND event_id='{event}'"
            attempts += sql("SELECT delivery_attempts FROM event_outbox" + where)
            received += sql("SELECT COUNT(*) FROM event_inbox" + where)
            processed += sql("SELECT COUNT(*) FROM subscriber_receipt" + where)
        assert (report["attempts"], report["received"], report["processed"]) == (attempts, received, processed)
        assert received == 3 and processed >= 3
    finally:
        run("down", "--volumes", timeout=90)
