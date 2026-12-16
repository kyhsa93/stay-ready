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
