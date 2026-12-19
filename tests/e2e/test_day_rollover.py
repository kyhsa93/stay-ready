"""TC-62 일반 예제의 서울 자정 경계와 재기동."""

from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path
from threading import Barrier

import pymysql
import pytest
from pymysql.constants import CLIENT

from simulator import live_examples, pms
from simulator.runtime import Runtime

BEFORE = datetime.fromisoformat("2026-12-18T23:59:59+09:00")
AFTER = datetime.fromisoformat("2026-12-19T00:00:00+09:00")
LATER = datetime.fromisoformat("2026-12-22T12:00:00+09:00")
TABLES = ("arrival", "mock_reservation", "mock_assignment", "mock_guest_notice",
          "mock_access_grant", "mock_room", "mock_room_condition", "readiness_check")


def boot(env, when, seed=False, expand=True, barrier=None):
    with pymysql.connect(**env.config, client_flag=CLIENT.MULTI_STATEMENTS) as conn:
        with conn.cursor() as db:
            db.execute("SET SESSION timestamp=%s", (when.timestamp(),))
            if seed:
                db.execute((Path(__file__).resolve().parents[2] / "database/examples.sql").read_text())
                while db.nextset():
                    pass
            if barrier:
                barrier.wait(timeout=10)
            if expand:
                live_examples.expand(db)
        conn.commit()


def check_today(env, when):
    # 격리 환경에서는 취소 웹훅을 소비하지 않으므로 PMS의 확정 예약과 입실 행을 대조한다.
    rows = env.sql("""SELECT r.property_id,COUNT(*) AS total,COUNT(a.reservation_id) AS matched
        FROM mock_reservation r LEFT JOIN arrival a
        ON a.property_id=r.property_id AND a.reservation_id=r.reservation_id
        AND a.check_in_date=r.check_in_date AND a.reservation_status='confirmed'
        WHERE r.check_in_date=%s AND r.status='confirmed' GROUP BY r.property_id""", (when.date(),))
    assert {r["property_id"]: (r["total"], r["matched"]) for r in rows} == {
        "p1": (20, 20), "p2": (20, 20),
    }
    assert not env.sql("""WITH confirmed AS (
        SELECT a.* FROM mock_assignment a JOIN mock_reservation r USING(property_id,reservation_id)
        WHERE r.status='confirmed')
        SELECT a.room_id FROM confirmed a JOIN confirmed b USING(property_id,room_id)
        WHERE a.reservation_id<b.reservation_id
        AND a.starts_on<b.ends_on AND b.starts_on<a.ends_on""")


def preserved(env, old):
    for table, rows in env.snapshot(*old).items():
        assert all(row in rows for row in old[table]), table


@pytest.mark.parametrize("expanded", [False, True])
def test_restart(env, expanded):
    boot(env, BEFORE, seed=True, expand=expanded)
    old = env.snapshot(*TABLES)
    assert len(old["arrival"]) == (40 if expanded else 5)
    boot(env, LATER)
    check_today(env, LATER)
    preserved(env, old)
    assert len(env.snapshot("arrival")["arrival"]) == len(old["arrival"]) + 40
    today = env.snapshot(*TABLES)
    boot(env, LATER)
    assert env.snapshot(*TABLES) == today


def test_midnight(env):
    boot(env, BEFORE, seed=True)
    runtime = Runtime(env.variables)
    runtime.start = BEFORE.astimezone(timezone.utc)
    for _ in range(4):
        live_examples.change(runtime, "p1")
    with runtime.transaction() as db:
        row = live_examples.example(db, "p1", "1301", {"SAMPLE-1301"})
        live_examples.revoke(db, row)
        pms.replace_assignment(db, row, "1318", "approved")
    live_examples.change(runtime, "p1")
    old = env.snapshot(*TABLES)
    assert any(a["ends_on"] > AFTER.date() for a in old["mock_assignment"])
    events = "SELECT property_id,event_id,event_type FROM event_outbox"
    prior = env.sql(events)
    runtime.start = AFTER.astimezone(timezone.utc)
    for step in range(5):
        for prop in ("p1", "p2"):
            live_examples.change(runtime, prop)
        if step == 0:
            check_today(env, AFTER)
            boot(env, AFTER)
    preserved(env, old)
    new = [e for e in env.sql(events) if e not in prior]
    for prop in ("p1", "p2"):
        assert {e["event_type"] for e in new if e["property_id"] == prop} == {
            "RoomConditionChanged", "ReservationChanged", "ReservationCancelled", "AssignmentChanged",
            "AccessGrantRevoked", "AccessGrantPrepared", "GuestNoticeDispatched",
        }
    check_today(env, AFTER)
    replenished = env.snapshot(*TABLES)
    boot(env, AFTER)
    assert env.snapshot(*TABLES) == replenished
    tomorrow = AFTER + timedelta(days=1)
    boot(env, tomorrow)
    check_today(env, tomorrow)
    preserved(env, replenished)


def test_room_key_collision(env):
    boot(env, BEFORE, seed=True)
    env.sql("INSERT INTO mock_room VALUES ('p2','918-D20261219','기존 객실','B')")
    old = env.snapshot(*TABLES, "event_outbox")
    boot(env, AFTER)
    assert env.snapshot(*old) == old


def test_concurrent_restart(env):
    boot(env, BEFORE, seed=True)
    barrier = Barrier(2)
    with ThreadPoolExecutor(2) as pool:
        list(pool.map(lambda _: boot(env, AFTER, barrier=barrier), range(2)))
    check_today(env, AFTER)
    assert len(env.snapshot("arrival")["arrival"]) == 80


@pytest.mark.parametrize("expanded", [False, True])
def test_partial(env, expanded):
    boot(env, BEFORE, seed=True, expand=expanded)
    env.sql("UPDATE mock_guest_notice SET operation_key='other' WHERE reservation_id='SAMPLE-801'")
    old = env.snapshot(*TABLES)
    boot(env, AFTER)
    assert env.snapshot(*TABLES) == old
