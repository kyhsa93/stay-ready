"""Run before any HTTP implementation exists."""

import pytest
from pymysql import IntegrityError


def test_mysql_schema_and_fk(env):
    assert (
        env.sql(
            "SELECT COUNT(*) n FROM information_schema.tables WHERE table_schema=DATABASE()"
        )[0]["n"]
        == 30
    )
    assert (
        env.sql(
            "SELECT COUNT(*) n FROM information_schema.triggers WHERE trigger_schema=DATABASE()"
        )[0]["n"]
        == 3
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
