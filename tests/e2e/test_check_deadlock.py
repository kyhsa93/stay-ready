"""TC-59 검사 완료 교착과 정기 검사 재개."""

import pytest

from test_operator import P, arrival, call
from test_webhooks import seed_arrival


def prepare(env):
    seed_arrival(env)
    env.sql("UPDATE mock_room_condition SET out_of_service=0,cleaned=1")
    return env.snapshot("mock_assignment", "mock_access_grant", "mock_guest_notice")


@pytest.mark.parametrize("failures,attempts", [(1, 2), (3, 3)])
def test_completion_deadlock(env, failures, attempts):
    effects = prepare(env)
    if failures == 3:
        env.sql(
            "INSERT INTO mock_reservation VALUES "
            "('p1','B',1,1,'confirmed','A','2026-12-16 08:00:00',"
            "'2026-12-16','2026-12-18','2026-12-16 06:30:00')"
        )
    env.sql("CREATE TABLE attempts (id INT AUTO_INCREMENT PRIMARY KEY) ENGINE=InnoDB")
    env.sql(f"""
        CREATE TRIGGER completion BEFORE UPDATE ON readiness_check FOR EACH ROW
        BEGIN
          IF OLD.reservation_id='A' AND OLD.status='pending' AND NEW.status='completed' THEN
            INSERT INTO attempts VALUES (NULL);
            IF LAST_INSERT_ID() <= {failures} THEN
              SIGNAL SQLSTATE '40001' SET MYSQL_ERRNO=1213,
                MESSAGE_TEXT='Deadlock found when trying to get lock; try restarting transaction';
            END IF;
          END IF;
        END
    """)
    env.control("app", "pause-dispatch")
    response = call(env, "PUT", P + "/readiness-checks/batch-deadlock",
                    actor="worker", json={"localDate": "2026-12-16"})
    assert response.status_code == 201
    env.until(lambda: env.sql("SELECT status FROM scheduled_property_check WHERE status!='pending'"))
    next_id = env.sql("SHOW CREATE TABLE attempts")[0]["Create Table"]
    assert f"AUTO_INCREMENT={attempts + 1} " in next_id, (next_id, env.sql("SELECT * FROM readiness_check"))
    assert env.sql("SELECT generation,status FROM readiness_check WHERE reservation_id='A'") == [
        dict(generation=1, status="completed" if failures == 1 else "pending")
    ]
    assert len(env.sql("SELECT history_id FROM reservation_history WHERE reservation_id='A' AND kind='recheck'")) == int(failures == 1)
    if failures == 3:
        assert env.sql("SELECT status FROM readiness_check WHERE reservation_id='B'") == [
            dict(status="completed")
        ]
    assert env.snapshot(*effects) == effects


def test_scheduled_pending_on_start(env):
    effects = prepare(env)
    arrival(env, "B")
    arrival(env, "C")
    env.sql("UPDATE arrival SET check_generation=1")
    env.sql("UPDATE arrival SET check_generation=2,last_checked_at='2026-12-16 06:29:45' WHERE reservation_id='B'")
    env.sql("""
        INSERT INTO readiness_check
        (check_id,property_id,reservation_id,assignment_version,generation,trigger_kind,requested_at,status,finished_at,verdict)
        VALUES
        ('current','p1','A',7,1,'scheduled','2026-12-16 06:29:00','pending',NULL,NULL),
        ('old','p1','B',7,1,'scheduled','2026-12-16 06:28:00','pending',NULL,NULL),
        ('latest','p1','B',7,2,'scheduled','2026-12-16 06:29:30','completed','2026-12-16 06:29:45','ready'),
        ('recent','p1','C',7,1,'scheduled','2026-12-16 06:29:01','pending',NULL,NULL)
    """)
    previous = env.sql("SELECT * FROM arrival WHERE reservation_id='B'")
    env.control("app", "pause-dispatch")
    arrival(env, "D")
    activation = call(env, "POST", P + "/arrivals/D/readiness-checks",
                      headers={"Idempotency-Key": "activate-worker"})
    assert activation.status_code == 201
    env.until(lambda: env.sql("SELECT check_id FROM readiness_check WHERE check_id='current' AND status='completed'"))
    assert env.sql("SELECT check_id,status,superseded_by FROM readiness_check "
                   "WHERE reservation_id IN ('A','B','C') ORDER BY check_id") == [
        dict(check_id="current", status="completed", superseded_by=None),
        dict(check_id="latest", status="completed", superseded_by=None),
        dict(check_id="old", status="superseded", superseded_by="latest"),
        dict(check_id="recent", status="pending", superseded_by=None),
    ]
    assert env.sql("SELECT * FROM arrival WHERE reservation_id='B'") == previous
    assert env.snapshot(*effects) == effects
