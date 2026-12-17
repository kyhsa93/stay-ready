"""Run before any HTTP implementation exists."""

import pytest
from pymysql import IntegrityError


def test_mysql_schema_and_fk(env):
    assert (
        env.sql(
            "SELECT COUNT(*) n FROM information_schema.tables WHERE table_schema=DATABASE()"
        )[0]["n"]
        == 33
    )
    assert (
        env.sql(
            "SELECT COUNT(*) n FROM information_schema.triggers WHERE trigger_schema=DATABASE()"
        )[0]["n"]
        == 6
    )
    before = env.snapshot("property", "mock_room")
    with pytest.raises(IntegrityError):
        env.sql("INSERT INTO mock_room VALUES ('missing','R','1203','standard')")
    assert env.snapshot("property", "mock_room") == before


def test_snapshot_consistent_across_concurrent_commit(env, monkeypatch):
    from pymysql.cursors import DictCursor

    original = DictCursor.fetchall
    reads = []

    def commit_after_first_read(cursor):
        rows = original(cursor)
        reads.append(True)
        if len(reads) == 1:
            env.sql("INSERT INTO mock_room VALUES ('p1','R','1203','standard')")
        return rows

    with monkeypatch.context() as patch:
        patch.setattr(DictCursor, "fetchall", commit_after_first_read)
        assert env.snapshot("property", "mock_room")["mock_room"] == []
    assert len(env.sql("SELECT * FROM mock_room")) == 1


def test_fixture_observation_clock_matches_launcher(env):
    from datetime import datetime, timezone

    expected = datetime.fromisoformat(env.variables["E2E_CLOCK"]).astimezone(
        timezone.utc
    )
    assert env.sql("SELECT UTC_TIMESTAMP() AS observed")[0][
        "observed"
    ] == expected.replace(tzinfo=None)


def test_db_sql_returns_list_for_empty_and_populated_queries(env):
    query = "SELECT property_id FROM mock_room"
    assert env.sql(query) == []
    env.sql("INSERT INTO mock_room VALUES ('p1','R','1203','standard')")
    assert env.sql(query) == [{"property_id": "p1"}]


def test_pending_backfill(env):
    from pathlib import Path

    import pymysql
    from pymysql.constants import CLIENT

    env.sql("DROP VIEW subscriber_pending_ready")
    env.sql("DROP TRIGGER enqueue_inbox")
    env.sql("INSERT INTO event_inbox VALUES ('pms','first','p1','test',JSON_OBJECT(),NOW(6)),"
            "('pms','later','p1','test',JSON_OBJECT(),NOW(6)),"
            "('readiness','internal','p1','test',JSON_OBJECT(),NOW(6))")
    env.sql("INSERT INTO subscriber_receipt VALUES ('room-change','pms','first',NOW(6))")
    script = (Path(__file__).resolve().parents[2] / "database/pending.sql").read_text()
    for _ in range(2):
        with pymysql.connect(**env.config, client_flag=CLIENT.MULTI_STATEMENTS) as db:
            with db.cursor() as cursor:
                cursor.execute(script)
                while cursor.nextset():
                    pass
        rows = env.sql("SELECT subscriber,event_id FROM subscriber_pending_ready ORDER BY subscriber,event_id")
        assert [(r["subscriber"], r["event_id"]) for r in rows] == [
            ("readiness", "first"), ("readiness", "later"),
            ("room-change", "internal"), ("room-change", "later"),
        ]
        assert env.sql("SELECT COUNT(*) n FROM subscriber_receipt") == [{"n": 1}]
