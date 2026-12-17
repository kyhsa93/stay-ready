import pymysql
import pytest

from simulator.seed import VERSION, initialize


def test_initialization_and_restart(env):
    config = dict(env.variables, MYSQL_HOST="127.0.0.1", SIM_PROPERTY_COUNT="3", SIM_ROOM_COUNT="4",
                  SIM_RESERVATION_COUNT="3", E2E_CLOCK="2026-12-15T23:00:00Z")
    assert initialize(config)
    assert VERSION in env.sql("SELECT configuration FROM simulation_seed")[0]["configuration"]
    assert env.sql("SELECT property_id,COUNT(*) AS n FROM arrival "
                   "WHERE check_in_date='2026-12-16' AND readiness='ready' "
                   "GROUP BY property_id ORDER BY property_id") == [
        {"property_id": p, "n": 3} for p in ("p1", "p2", "p3")
    ]
    assert env.sql("SELECT COUNT(*) AS n FROM condition_observation WHERE status='met'") == [{"n": 45}]
    assert env.sql(
        "SELECT a.property_id FROM arrival a JOIN mock_assignment m USING(property_id,reservation_id,room_id) "
        "JOIN mock_guest_notice n USING(property_id,reservation_id,room_id,assignment_version) "
        "JOIN mock_access_grant g USING(property_id,reservation_id,room_id,assignment_version) "
        "WHERE a.reservation_id='A' AND a.room_id='1203' AND n.status='succeeded' "
        "AND g.revoked_at IS NULL AND m.starts_on=a.check_in_date AND m.ends_on=a.check_out_date "
        "ORDER BY a.property_id"
    ) == [{"property_id": p} for p in ("p1", "p2", "p3")]
    assert env.sql(
        "SELECT COUNT(*) AS n FROM mock_room_condition WHERE room_id='1205' AND cleaned=1 "
        "AND inspected=1 AND out_of_service=0"
    ) == [{"n": 3}]
    assert not env.sql("SELECT * FROM mock_assignment WHERE room_id='1205'")
    env.sql("UPDATE mock_room_condition SET out_of_service=1 WHERE property_id='p1' AND room_id='1203'")
    before = env.snapshot("mock_room_condition", "mock_assignment", "arrival", "simulation_seed")
    assert not initialize(config)
    with pytest.raises(ValueError):
        initialize(dict(config, SIM_SEED="changed"))
    assert before == env.snapshot(*before)


def test_failed_seed_rolls_back(env):
    env.sql("INSERT INTO mock_room VALUES ('p2','1205','1205','A')")
    with pytest.raises(pymysql.IntegrityError):
        initialize(dict(env.variables, MYSQL_HOST="127.0.0.1", SIM_ROOM_COUNT="2", SIM_RESERVATION_COUNT="1"))
    assert not env.sql("SELECT * FROM simulation_seed")
    assert not env.sql("SELECT * FROM arrival")
    assert not env.sql("SELECT * FROM mock_reservation")
    assert env.sql("SELECT property_id FROM mock_room") == [{"property_id": "p2"}]
