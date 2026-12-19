from datetime import datetime, timezone, timedelta
from pathlib import Path

import pymysql
import pytest
import requests
from pymysql.constants import CLIENT

from simulator import live_examples
from simulator.runtime import Runtime, running


def test_live_examples(env, monkeypatch):
    runtime = Runtime(env.variables)
    runtime.start = datetime.now(timezone.utc)
    with pymysql.connect(**env.config, client_flag=CLIENT.MULTI_STATEMENTS) as connection:
        with connection.cursor() as db:
            db.execute((Path(__file__).resolve().parents[1] / "database/examples.sql").read_text())
            while db.nextset():
                pass
            db.execute("INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,trigger_kind,"
                       "requested_at,status) VALUES ('live-SAMPLE-918','p1','SAMPLE-1203',2,'scheduled',NOW(),'pending')")
            live_examples.expand(db)
            db.execute("SELECT COUNT(*) FROM arrival")
            assert db.fetchone() == (5,)
            db.execute("DELETE FROM readiness_check WHERE check_id='live-SAMPLE-918'")
            live_examples.expand(db)
            live_examples.expand(db)
            db.execute("SELECT property_id,COUNT(*) FROM arrival GROUP BY property_id ORDER BY property_id")
            assert db.fetchall() == (("p1", 20), ("p2", 20))
            connection.commit()

    def fail(db, envelope):
        raise pymysql.OperationalError()

    with monkeypatch.context() as patch:
        patch.setattr(live_examples, "enqueue", fail)
        with pytest.raises(pymysql.OperationalError):
            live_examples.change(runtime, "p1")
    assert not env.sql("SELECT * FROM mock_room_condition WHERE source_version>1")
    with runtime.transaction() as db:
        db.execute("UPDATE mock_room_condition SET cleaned=0 WHERE room_id IN ('902','905','903')")
    protected = env.sql("SELECT * FROM mock_room_condition WHERE room_id IN ('1203','1205','1207','1209','801','802') ORDER BY room_id")
    for step in range(10):
        if step == 2:
            with monkeypatch.context() as patch:
                patch.setattr(live_examples.messaging, "enqueue", fail)
                with pytest.raises(pymysql.OperationalError):
                    live_examples.change(runtime, "p1")
            assert not env.sql("SELECT * FROM mock_access_grant WHERE revoked_at IS NOT NULL")
            assert not env.sql("SELECT * FROM mock_reservation WHERE assignment_version > 1")
            assert not env.sql("SELECT * FROM event_outbox WHERE producer='access'")
        if step == 5:
            runtime = Runtime(env.variables)
            runtime.start = datetime.now(timezone.utc)
        for prop in ("p1", "p2"):
            live_examples.change(runtime, prop)
    assert env.sql("SELECT COUNT(*) AS n FROM mock_reservation WHERE status='confirmed'") == [{"n": 40}]
    assert protected == env.sql("SELECT * FROM mock_room_condition WHERE room_id IN ('1203','1205','1207','1209','801','802') ORDER BY room_id")
    for prop, base in (("p1", 1301), ("p2", 901)):
        events = env.sql("SELECT event_type FROM event_outbox WHERE property_id=%s", (prop,))
        assert {e["event_type"] for e in events} == {
            "RoomConditionChanged", "ReservationChanged", "ReservationCancelled", "AssignmentChanged",
            "AccessGrantRevoked", "AccessGrantPrepared", "GuestNoticeDispatched",
        }
        assert env.sql("""SELECT reservation_id FROM mock_reservation
                          WHERE property_id=%s AND status='cancelled' ORDER BY reservation_id""", (prop,)) == [
            {"reservation_id": f"SAMPLE-{base+2}{suffix}"} for suffix in ("", "-1")
        ]
        assert env.sql("""SELECT a.room_id,m.assignment_version FROM mock_reservation m
                          JOIN mock_assignment a USING(property_id,reservation_id)
                          JOIN mock_access_grant g USING(property_id,reservation_id,room_id,assignment_version)
                          JOIN mock_guest_notice n USING(property_id,reservation_id,room_id,assignment_version)
                          WHERE m.property_id=%s AND m.assignment_version>1 AND n.status='succeeded'
                          AND g.revoked_at IS NULL ORDER BY a.room_id""", (prop,)) == [
            {"room_id": str(base + offset), "assignment_version": 3} for offset in (1, 4)
        ]
        assert env.sql("""SELECT event_id FROM event_outbox WHERE producer='housekeeping'
                          AND property_id=%s AND event_id LIKE 'cycle-%%' ORDER BY event_id""", (prop,)) == [
            {"event_id": f"cycle-{prop}-{n:012}"} for n in range(1, 11)
        ]
    runtime.start += timedelta(days=1)
    live_examples.change(runtime, "p1")
    assert not env.sql("SELECT * FROM event_outbox WHERE event_id='cycle-p1-000000000011'")

    today = (runtime.clock + timedelta(hours=9)).date()
    with running(runtime):
        for prop, grade, spare in (("p1", "A", "1209"), ("p1", "B", "1318"), ("p2", "B", "919")):
            response = requests.get(
                env.urls["pms"] + f"/api/v1/properties/{prop}/available-rooms",
                headers={"Authorization": "Bearer " + env.tokens["worker"]},
                params=dict(grade=grade, checkInDate=today.isoformat(),
                            checkOutDate=(today + timedelta(days=1)).isoformat()),
                timeout=2,
            )
            assert response.json()["items"] == [dict(roomId=f"{spare}-D{today:%Y%m%d}", grade=grade)]
