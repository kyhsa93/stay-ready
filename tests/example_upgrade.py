"""SC-01·02·11·30 일반 Compose의 기존 빈 볼륨과 부분 데이터 보존."""

import os

import pytest

from tests.compose_startup import run, services


@pytest.mark.skipif(os.getenv("RUN_PROFILE_CHECK") != "1", reason="격리 Compose 실행 선택 필요")
def test_example_upgrade(run):
    services(run, "")

    def sql(statement):
        return run("", "exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                   "test", statement).stdout.strip()

    def start():
        run("", "up", "--build", "--wait", "simulator", timeout=600)

    def stop():
        run("", "stop", "simulator", timeout=90)

    counts = (
        "SELECT (SELECT COUNT(*) FROM arrival),(SELECT COUNT(*) FROM mock_reservation),"
        "(SELECT COUNT(*) FROM mock_room),(SELECT COUNT(*) FROM change_case)"
    )
    try:
        run("", "up", "--wait", "database", timeout=180)
        assert sql(counts) == "5\t5\t6\t1"
        sql(
            "DELETE FROM reservation_history; DELETE FROM change_case; DELETE FROM readiness_problem;"
            "DELETE FROM condition_observation; DELETE FROM readiness_check; DELETE FROM mock_guest_notice;"
            "DELETE FROM mock_access_grant; DELETE FROM mock_room_condition; DELETE FROM mock_assignment;"
            "DELETE FROM mock_reservation; DELETE FROM arrival; DELETE FROM mock_room WHERE room_id <> '801';"
            "INSERT INTO scheduled_property_check VALUES ('p1','periodic-123',CURRENT_DATE,'succeeded',UTC_TIMESTAMP())"
        )
        start()
        assert sql(counts) == "0\t0\t1\t0"
        stop()
        sql("DELETE FROM mock_room")
        start()
        assert sql(counts) == "40\t40\t41\t1"
        assert sql("SELECT COUNT(*) FROM arrival WHERE check_in_date=DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR)") == "40"
        assert sql("SELECT check_id,status FROM scheduled_property_check") == "periodic-123\tsucceeded"
        stop()
        sql("UPDATE arrival SET check_in_date='2020-01-01'; UPDATE mock_reservation SET check_in_date='2020-01-01'")
        start()
        assert sql(counts) == "40\t40\t41\t1"
        for table in ("arrival", "mock_reservation"):
            assert sql(f"SELECT COUNT(*) FROM {table} WHERE check_in_date='2020-01-01'") == "40"
    finally:
        run("", "down", "--volumes", timeout=90)
