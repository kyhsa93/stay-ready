"""Room-change race and recovery scenarios from the published REST contract."""

import pytest

from test_webhooks import CASES, envelope, seed_arrival, send


def proposed_change(env):
    seed_arrival(env)
    assert send(env, envelope(CASES[3])).status_code == 202
    proposals = env.until(
        lambda: env.sql(
            "SELECT change_id, proposal_id FROM room_proposal WHERE status='pending'"
        )
    )
    (proposal,) = proposals
    base = "/api/v1/properties/p1/room-changes/" + proposal["change_id"]
    return base, base + "/proposals/" + proposal["proposal_id"] + "/approval"


def approve(env, path):
    return env.request("app", "PUT", path, json={"expectedReservationVersion": 12})


def change_state(env, path, stage):
    response = env.request("app", "GET", path)
    assert response.status_code == 200, response.text
    return response.json() if response.json()["stage"] == stage else None


@pytest.mark.parametrize("available", [True, False])
def test_tc50_recheck_candidate_after_source_recovers(env, available):
    _, approval = proposed_change(env)
    env.control(
        "housekeeping",
        "fail-next",
        method="GET",
        path="/api/v1/properties/p1/rooms/1205/condition",
        status=503,
    )
    assert approve(env, approval).status_code == 503
    assert not env.sql("SELECT * FROM proposal_approval")
    assert not env.sql("SELECT * FROM operation WHERE kind='assignment-change'")
    if not available:
        env.sql(
            "UPDATE mock_room_condition SET inspected=0,source_version=source_version+1 "
            "WHERE property_id='p1' AND room_id='1205'"
        )
    result = approve(env, approval)
    assert result.status_code == (201 if available else 409), result.text
    if available:
        env.control(
            "housekeeping",
            "fail-next",
            method="GET",
            path="/api/v1/properties/p1/rooms/1205/condition",
            status=503,
        )
        assert approve(env, approval).status_code == 200
    assert len(env.sql("SELECT * FROM proposal_approval")) == int(available)
    assert len(
        env.sql("SELECT * FROM operation WHERE kind='assignment-change'")
    ) == int(available)


@pytest.mark.parametrize("replacement", [False, True])
def test_tc32_pms_conflict_after_approval(env, replacement):
    change, approval = proposed_change(env)
    env.control("app", "pause-dispatch", kind="assignment-change")
    assert approve(env, approval).status_code == 201
    env.sql(
        "INSERT INTO mock_reservation SELECT property_id,'B',1,1,status,required_grade,"
        "check_in_at,check_in_date,check_out_date,observed_at FROM mock_reservation WHERE reservation_id='A'"
    )
    env.sql(
        "INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin) "
        "VALUES ('p1','B','1205','2026-12-16','2026-12-18','approved')"
    )
    if replacement:
        env.sql("INSERT INTO mock_room VALUES ('p1','1207','1207','A')")
        env.sql(
            "INSERT INTO mock_room_condition VALUES ('p1','1207',1,1,0,'staff',1,UTC_TIMESTAMP())"
        )
    env.control("app", "resume-dispatch", kind="assignment-change")
    if replacement:
        (alternate,) = env.until(
            lambda: env.sql(
                "SELECT proposal_id FROM room_proposal WHERE room_id='1207' AND status='pending'"
            )
        )
        new_path = change + "/proposals/" + alternate["proposal_id"] + "/approval"
        assert approve(env, new_path).status_code == 201
        env.until(lambda: change_state(env, change, "completed"))
        assert env.sql(
            "SELECT room_id FROM mock_assignment WHERE property_id='p1' AND reservation_id='A'"
        ) == [{"room_id": "1207"}]
        assert env.sql(
            "SELECT room_id FROM mock_guest_notice WHERE property_id='p1' AND reservation_id='A' "
            "AND notice_kind='room-change' AND status='succeeded'"
        ) == [{"room_id": "1207"}]
    else:
        body = env.until(lambda: change_state(env, change, "blocked"))
        assert body["blockedReason"] == "no-eligible-room"
    assert env.sql("SELECT status FROM room_proposal WHERE room_id='1205'") == [
        {"status": "superseded"}
    ]
    assert env.request("app", "GET", approval).status_code == 200
    assert not env.sql(
        "SELECT * FROM mock_guest_notice WHERE reservation_id='A' AND room_id='1205'"
    )


@pytest.mark.parametrize("new_check_fails", [False, True])
def test_tc49_final_check_superseded_by_manual_check(env, new_check_fails):
    change, approval = proposed_change(env)
    env.control("app", "hold-check-before-commit", trigger="final")
    assert approve(env, approval).status_code == 201
    env.until(
        lambda: env.sql(
            "SELECT check_id FROM readiness_check WHERE trigger_kind='final' AND status='pending'"
        )
    )
    if new_check_fails:
        env.control("app", "fail-next-check", trigger="manual")
    response = env.request(
        "app",
        "POST",
        "/api/v1/properties/p1/arrivals/A/readiness-checks",
        headers={"Idempotency-Key": "manual-during-final"},
    )
    assert response.status_code == 201

    def manual_finished():
        row = env.sql(
            "SELECT status FROM readiness_check WHERE request_key='manual-during-final'"
        )
        return row and row[0]["status"] == (
            "failed" if new_check_fails else "completed"
        )

    env.until(manual_finished)
    env.control("app", "release-check-before-commit", trigger="final")
    env.until(
        lambda: env.sql(
            "SELECT check_id FROM readiness_check WHERE trigger_kind='final' AND status='superseded'"
        )
    )
    if new_check_fails:
        assert change_state(env, change, "rechecking")
        assert (
            env.request(
                "app",
                "POST",
                "/api/v1/properties/p1/arrivals/A/readiness-checks",
                headers={"Idempotency-Key": "after-failure"},
            ).status_code
            == 201
        )
    env.until(lambda: change_state(env, change, "completed"))
    assert (
        len(
            env.sql(
                "SELECT notice_id FROM mock_guest_notice WHERE room_id='1205' AND status='succeeded'"
            )
        )
        == 1
    )
