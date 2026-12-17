"""SC-02~06 배치 실행과 이벤트 소비의 MySQL 잠금 경로 대조 실험."""

import json
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from threading import Barrier

import pymysql

from test_operator import arrival

ROOT = Path(__file__).resolve().parents[2] / "backend/src/main/kotlin/stayready"
WORK = (("batch", "A"), ("event", "A"), ("event", "B"), ("event", "B"), ("event", "C"))
BATCH = (
    "SELECT b.local_date,p.time_zone,b.status,b.updated_at FROM scheduled_property_check b "
    "JOIN property p USING(property_id) WHERE b.property_id=%s AND b.check_id=%s"
)
EVENT = "SELECT time_zone FROM property WHERE property_id=%s"


def execute(connection, cur, current, kind, reservation, counts):
    key = None
    try:
        connection.begin()
        if kind == "batch":
            mode = " FOR UPDATE OF b FOR SHARE OF p" if current else " FOR UPDATE"
            cur.execute(BATCH + mode, ("p1", "batch458"))
            assert cur.fetchone()[1] == "Asia/Seoul"
        else:
            cur.execute(EVENT + (" FOR SHARE" if current else " FOR UPDATE"), ("p1",))
            assert cur.fetchone()[0] == "Asia/Seoul"
            if current:
                cur.execute("SELECT SHA2(JSON_ARRAY(DATABASE(), %s, %s, JSON_EXTRACT(%s, '$.sourceId')), 256)",
                            ("p1", "pms", json.dumps({"sourceId": reservation})))
                value = cur.fetchone()[0]
                cur.execute("SELECT GET_LOCK(%s, 0)", (value,))
                acquired = cur.fetchone()[0]
                assert acquired in (0, 1)
                if not acquired:
                    connection.rollback()
                    counts["busy"] += 1
                    return False
                key = value
        cur.execute("SELECT 1 FROM arrival WHERE property_id=%s AND reservation_id=%s FOR UPDATE",
                    ("p1", reservation))
        assert cur.fetchone() == (1,)
        time.sleep(0.005)
        connection.commit()
        counts[kind] += 1
        return True
    except pymysql.MySQLError as error:
        connection.rollback()
        if error.args[0] not in (1205, 1213):
            raise
        counts["deadlock" if error.args[0] == 1213 else "timeout"] += 1
        return False
    finally:
        if key:
            cur.execute("SELECT RELEASE_LOCK(%s)", (key,))
            assert cur.fetchone() == (1,)


def measure(env, current, loops):
    gate = Barrier(len(WORK), timeout=20)

    def worker(task):
        counts = Counter()
        with pymysql.connect(**env.config, autocommit=True) as db, db.cursor() as cur:
            cur.execute("SET SESSION innodb_lock_wait_timeout=3")
            gate.wait()
            start = time.monotonic()
            for _ in range(loops):
                for attempt in range(200):
                    if execute(db, cur, current, *task, counts):
                        break
                    counts["retry"] += 1
                    time.sleep(0.005)
                else:
                    counts["failed"] += 1
            return counts, start, time.monotonic()

    with ThreadPoolExecutor(max_workers=len(WORK)) as pool:
        results = list(pool.map(worker, WORK))
    counts = sum((r[0] for r in results), Counter())
    elapsed = max(r[2] for r in results) - min(r[1] for r in results)
    success = counts["batch"] + counts["event"]
    return dict(success=success, batch=counts["batch"], event=counts["event"],
                failed=counts["failed"], deadlock=counts["deadlock"], timeout=counts["timeout"],
                busy=counts["busy"], retry=counts["retry"], seconds=round(elapsed, 4),
                success_per_s=round(success / elapsed, 2))


def test_lock_throughput(env):
    batch = (ROOT / "readiness/infrastructure/persistence/BatchRepositoryImpl.kt").read_text()
    event = (ROOT / "delivery/infrastructure/JdbcEventStore.kt").read_text()
    assert 'load(propertyId, checkId, " FOR UPDATE OF b FOR SHARE OF p")' in batch
    assert EVENT.replace("%s", "?") + " FOR SHARE" in event
    assert "GET_LOCK(?, 0)" in event and "RELEASE_LOCK(?)" in event
    for reservation in "ABC":
        arrival(env, reservation)
    env.sql("INSERT INTO scheduled_property_check VALUES ('p1','batch458','2026-12-16','pending',UTC_TIMESTAMP())")
    for current in (False, True):
        measure(env, current, 3)
    for number in range(4):
        for current in (bool(number % 2), not bool(number % 2)):
            metrics = measure(env, current, 40)
            print("LOCK458", json.dumps(dict(current=current, round=number, **metrics), sort_keys=True))
            assert metrics["success"] == 40 * len(WORK)
            assert metrics["retry"] == metrics["busy"] + metrics["deadlock"] + metrics["timeout"]
