from datetime import datetime, timezone
from pathlib import Path

import pymysql
import pytest
from pymysql.constants import CLIENT

from simulator import live_examples
from simulator.runtime import Runtime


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
    for prop in ("p1", "p2", "p1"):
        live_examples.change(runtime, prop)
    assert env.sql("SELECT room_id FROM mock_room_condition WHERE source_version=2 ORDER BY room_id") == [
        dict(room_id=room) for room in ("1301", "1302", "901")
    ]
    assert env.sql("SELECT event_id FROM event_outbox ORDER BY event_id") == [
        dict(event_id=e) for e in ("live-p1-1301-2", "live-p1-1302-2", "live-p2-901-2")
    ]
