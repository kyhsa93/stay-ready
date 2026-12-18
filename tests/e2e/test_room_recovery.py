"""TC-60 원객실 수리와 동일 배정 권한 복구."""

from test_change_recovery import approve, proposed_change
from test_webhooks import CASES, envelope, seed_arrival, send


def condition(env, version, fault=False, inspected=True):
    env.control("app", "set-clock", at=f"2026-12-16T15:30:{version:02d}+09:00")
    env.sql("UPDATE mock_room_condition SET out_of_service=%s,inspected=%s,source_version=%s "
            "WHERE room_id='1203'", (fault, inspected, version))
    body = envelope(CASES[3])
    body.update(eventId=f"condition-{version}", sourceVersion=version)
    body["data"].update(outOfService=fault, inspected=inspected)
    assert send(env, body).status_code == 202
    assert send(env, body).status_code == 202


def detail(env):
    response = env.request("app", "GET", "/api/v1/properties/p1/arrivals/A")
    assert response.status_code == 200
    return response.json()


def restored(env, count, extra_cases=0):
    env.until(lambda: len(env.sql("""
        SELECT o.operation_key FROM operation o
        JOIN mock_access_grant g ON g.property_id=o.property_id AND g.prepare_key=o.operation_key
        WHERE o.kind='access-grant' AND o.status='succeeded'
    """)) == count)
    env.until(lambda: env.sql("""
        SELECT r.check_id FROM readiness_check r JOIN arrival a USING(property_id,reservation_id)
        WHERE r.property_id='p1' AND r.reservation_id='A' AND r.generation=a.check_generation
          AND r.status='completed' AND r.verdict='ready'
    """))
    item = detail(env)
    assert item["readiness"] == "ready"
    assert item["roomId"] == "1203" and not item.get("activeRoomChangeId")
    assert not item["reasonCodes"]
    grants = env.sql("SELECT room_id,assignment_version,revoked_at FROM mock_access_grant")
    assert len(grants) == count + 1
    assert all(g["room_id"] == "1203" and g["assignment_version"] == 7 for g in grants)
    assert sum(g["revoked_at"] is None for g in grants) == 1
    assert len(env.sql("SELECT * FROM operation WHERE kind='access-grant' AND status='succeeded'")) == count
    assert len(env.sql("SELECT * FROM change_case WHERE stage='cancelled' AND blocked_reason IS NULL")) == count + extra_cases
    assert not env.sql("SELECT * FROM room_proposal WHERE status='pending'")
    assert env.sql("SELECT * FROM reservation_history WHERE kind='access-revocation'")


def test_repeated_recovery_without_candidate(env):
    seed_arrival(env)
    env.sql("UPDATE mock_room_condition SET inspected=0 WHERE room_id='1205'")
    before = env.snapshot("mock_assignment", "mock_guest_notice", "proposal_approval")
    for count in (1, 2):
        condition(env, count * 3 + 5, fault=True)
        env.until(lambda: "no-eligible-room" in detail(env)["reasonCodes"])
        env.until(lambda: not env.sql("SELECT * FROM mock_access_grant WHERE revoked_at IS NULL"))
        condition(env, count * 3 + 6, inspected=False)
        env.until(lambda: "inspection-incomplete" in detail(env)["reasonCodes"])
        env.until(lambda: not detail(env).get("activeRoomChangeId"))
        assert "no-eligible-room" not in detail(env)["reasonCodes"]
        assert len(env.sql("SELECT * FROM operation WHERE kind='access-grant'")) == count - 1
        condition(env, count * 3 + 7)
        restored(env, count)
        assert env.snapshot(*before) == before


def test_repair_before_approval_with_pending_revocation(env):
    env.control("app", "pause-dispatch", kind="access-revocation")
    _, approval = proposed_change(env)
    env.until(lambda: env.sql("SELECT * FROM operation WHERE kind='access-revocation'"))
    condition(env, 9)
    env.until(lambda: env.sql("SELECT * FROM change_case WHERE stage='cancelled'"))
    assert approve(env, approval).status_code == 409
    assert not env.sql("SELECT * FROM operation WHERE kind='access-grant'")
    assert not env.sql("SELECT * FROM proposal_approval")
    assert detail(env)["readiness"] != "ready"
    env.control("app", "resume-dispatch", kind="access-revocation")
    env.until(lambda: env.sql("SELECT * FROM mock_access_grant WHERE revoked_at IS NOT NULL"))
    restored(env, 1)


def test_approval_before_repair(env):
    _, approval = proposed_change(env)
    env.control("app", "pause-dispatch", kind="assignment-change")
    assert approve(env, approval).status_code == 201
    condition(env, 9)
    env.control("app", "resume-dispatch", kind="assignment-change")
    env.until(lambda: env.sql("SELECT * FROM change_case WHERE stage='completed'"))
    assert detail(env)["roomId"] == "1205"
    assert env.sql("SELECT room_id FROM mock_access_grant WHERE revoked_at IS NULL") == [{"room_id": "1205"}]


def test_recover_accumulated_blocks_after_one_revocation(env):
    seed_arrival(env)
    env.sql("UPDATE mock_room_condition SET inspected=0 WHERE room_id='1205'")
    condition(env, 8, fault=True)
    env.until(lambda: "no-eligible-room" in detail(env)["reasonCodes"])
    env.until(lambda: env.sql("SELECT * FROM operation WHERE kind='access-revocation' AND status='succeeded'"))
    env.until(lambda: "grant-missing" in detail(env)["reasonCodes"])
    env.sql("""
        UPDATE readiness_problem p JOIN change_case c USING(problem_id)
        SET p.closed_at=p.opened_at+INTERVAL 10000 MICROSECOND WHERE c.stage='blocked'
    """)
    env.sql("""
        INSERT INTO readiness_problem
            (problem_id,property_id,reservation_id,target_key,reason_code,opened_at,closed_at)
        WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<77)
        SELECT CONCAT('legacy-',n),p.property_id,p.reservation_id,p.target_key,p.reason_code,
               p.opened_at+INTERVAL (20000*n) MICROSECOND,
               IF(n=77,NULL,p.opened_at+INTERVAL (20000*n+10000) MICROSECOND)
        FROM readiness_problem p JOIN change_case c USING(problem_id) CROSS JOIN seq
        WHERE c.stage='blocked'
    """)
    env.sql("""
        INSERT INTO change_case
            (change_id,property_id,reservation_id,problem_id,original_room_id,stage,blocked_reason,created_at,updated_at)
        SELECT problem_id,property_id,reservation_id,problem_id,'1203','blocked','no-eligible-room',opened_at,opened_at
        FROM readiness_problem WHERE problem_id LIKE 'legacy-%'
    """)
    assert len(env.sql("SELECT * FROM change_case WHERE stage='blocked'")) == 78
    env.control("app", "set-clock", at="2026-12-16T15:30:15+09:00")
    env.sql("UPDATE mock_room_condition SET out_of_service=0,source_version=9 WHERE room_id='1203'")
    body = envelope(CASES[3])
    body.update(eventId="repair-legacy", sourceVersion=9)
    body["data"].update(outOfService=False)
    assert send(env, body).status_code == 202
    restored(env, 1, extra_cases=77)
    assert len(env.sql("SELECT * FROM operation WHERE kind='access-grant'")) == 1
