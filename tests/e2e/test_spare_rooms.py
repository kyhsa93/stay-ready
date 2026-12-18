"""TC-61 기본 예제 확장과 승인 배정 보존."""

from datetime import datetime, timezone
from pathlib import Path

import pymysql
from pymysql.constants import CLIENT

from simulator import access, live_examples, messaging, pms
from simulator.runtime import Runtime

SITES = (("p1", "1301", "1318"), ("p2", "901", "919"))
SPARES = "room_id IN ('1318','919')"


def expand(env, fresh=False):
    with pymysql.connect(**env.config, client_flag=CLIENT.MULTI_STATEMENTS) as conn:
        with conn.cursor() as db:
            if fresh:
                db.execute((Path(__file__).resolve().parents[2] / "database/examples.sql").read_text())
                while db.nextset():
                    pass
            live_examples.expand(db)
        conn.commit()


def available(env):
    return env.sql(f"""SELECT property_id,room_id FROM mock_room r JOIN mock_room_condition
        USING(property_id,room_id) WHERE {SPARES} AND grade='B' AND cleaned=1 AND inspected=1
        AND out_of_service=0 AND NOT EXISTS (SELECT 1 FROM mock_assignment a
        WHERE a.property_id=r.property_id AND a.room_id=r.room_id) ORDER BY property_id""")


def test_spare_upgrade(env):
    expand(env, True)
    expected = [dict(property_id=p, room_id=s) for p, _, s in SITES]
    assert available(env) == expected
    for table in ("mock_room_condition", "mock_room"):
        env.sql(f"DELETE FROM {table} WHERE {SPARES}")
    before = env.snapshot("mock_reservation", "mock_assignment", "mock_guest_notice", "mock_access_grant")
    expand(env)
    expand(env)
    assert available(env) == expected
    assert env.snapshot(*before) == before
    env.sql(f"UPDATE mock_room_condition SET out_of_service=1 WHERE {SPARES}")
    expand(env)
    assert not available(env)


def test_non_example(env):
    expand(env, True)
    for table in ("mock_room_condition", "mock_room"):
        env.sql(f"DELETE FROM {table} WHERE {SPARES}")
    env.sql("UPDATE property SET name='일반 지점' WHERE property_id='p1'")
    before = env.snapshot("mock_room", "mock_room_condition", "mock_reservation", "mock_assignment")
    expand(env)
    assert env.snapshot(*before) == before


def test_cycle_after_approval(env):
    expand(env, True)
    runtime = Runtime(env.variables)
    runtime.start = datetime.now(timezone.utc)
    for prop, original, spare in SITES:
        for _ in range(4):
            live_examples.change(runtime, prop)
        rid = "SAMPLE-" + original
        with runtime.transaction() as db:
            row = live_examples.example(db, prop, original, {rid})
            assert row["out_of_service"]
            live_examples.revoke(db, row)
            pms.replace_assignment(db, row, spare, "approved")
            body = dict(reservationId=rid, roomId=spare, assignmentVersion=2)
            access.prepare(db, ("access", prop, "grant-" + rid), rid,
                           dict(body, checkInDate=row["check_in_date"].isoformat(),
                                checkOutDate=row["check_out_date"].isoformat()))
            messaging.send_notice(db, ("messaging", prop, "move-" + rid), rid,
                                  dict(body, noticeKind="room-change"))
        expand(env)
        events = "SELECT event_id,event_type FROM event_outbox WHERE property_id=%s"
        prior = {e["event_id"] for e in env.sql(events, (prop,))}
        for _ in range(5):
            live_examples.change(runtime, prop)
        assert {e["event_type"] for e in env.sql(events, (prop,)) if e["event_id"] not in prior} == {
            "RoomConditionChanged", "ReservationChanged", "ReservationCancelled", "AssignmentChanged",
            "AccessGrantPrepared", "AccessGrantRevoked", "GuestNoticeDispatched",
        }
        assert env.sql("""SELECT a.room_id FROM mock_assignment a JOIN mock_access_grant g
            USING(property_id,reservation_id,room_id) JOIN mock_guest_notice n
            USING(property_id,reservation_id,room_id,assignment_version)
            WHERE a.property_id=%s AND a.reservation_id=%s AND a.origin='approved'
            AND g.revoked_at IS NULL AND g.assignment_version=2 AND n.status='succeeded'""",
            (prop, rid)) == [dict(room_id=spare)]
        assert len(env.sql("SELECT * FROM mock_reservation WHERE property_id=%s AND status='confirmed'", (prop,))) == 20
        occupant = "SAMPLE-" + str(int(original) + 5)
        with runtime.transaction() as db:
            db.execute("UPDATE mock_room_condition SET cleaned=1,inspected=1,out_of_service=0,"
                       "source_version=source_version+1 WHERE property_id=%s AND room_id=%s", (prop, original))
            db.execute("SELECT * FROM mock_reservation WHERE property_id=%s AND reservation_id=%s FOR UPDATE",
                       (prop, occupant))
            pms.replace_assignment(db, db.fetchone(), original, "approved")
        protected = """SELECT m.*,a.*,c.* FROM mock_reservation m JOIN mock_assignment a
                       USING(property_id,reservation_id) JOIN mock_room_condition c USING(property_id,room_id)
                       WHERE m.property_id=%s AND m.reservation_id=%s"""
        before = env.sql(protected, (prop, occupant))
        assert len(before) == 1 and before[0]["room_id"] == original
        for restart in (False, True):
            if restart:
                expand(env)
                runtime = Runtime(env.variables)
                runtime.start = datetime.now(timezone.utc)
            prior = {e["event_id"] for e in env.sql(events, (prop,))}
            for _ in range(5):
                live_examples.change(runtime, prop)
                assert env.sql(protected, (prop, occupant)) == before
            assert {e["event_type"] for e in env.sql(events, (prop,)) if e["event_id"] not in prior} >= {
                "ReservationChanged", "ReservationCancelled", "AssignmentChanged",
                "AccessGrantPrepared", "AccessGrantRevoked", "GuestNoticeDispatched",
            }
            assert len(env.sql("SELECT * FROM mock_reservation WHERE property_id=%s AND status='confirmed'", (prop,))) == 20
    assert not available(env)
