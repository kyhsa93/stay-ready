"""TC-29/46: observable boundaries of an external command and a cancellation."""

import pytest

from test_webhooks import CASES, envelope, seed_arrival, send


def revoked(env):
    return env.sql(
        "SELECT grant_id FROM mock_access_grant WHERE property_id='p1' "
        "AND reservation_id='A' AND revoked_at IS NOT NULL"
    )


def key_for_revoke(env):
    return env.until(
        lambda: env.sql(
            "SELECT operation_key FROM operation WHERE "
            "reservation_id='A' AND kind='access-revocation'"
        )
    )[0]["operation_key"]


def cancel(env):
    env.sql(
        "UPDATE mock_reservation SET status='cancelled', reservation_version=13 "
        "WHERE property_id='p1' AND reservation_id='A'"
    )
    event = envelope(CASES[1])
    event.update(eventId="cancel-13", sourceVersion=13)
    assert send(env, event).status_code == 202
    env.until(
        lambda: bool(
            env.sql(
                "SELECT reservation_id FROM arrival WHERE "
                "reservation_id='A' AND readiness='excluded'"
            )
        )
    )


@pytest.mark.parametrize(
    "point,expected", [("before-handoff", "cancelled"), ("after-handoff", "succeeded")]
)
def test_cancel_at_external_command_handoff(env, point, expected):
    seed_arrival(env)
    env.control("app", "hold-operation", kind="access-revocation", point=point)
    assert send(env, envelope(CASES[3])).status_code == 202
    key = key_for_revoke(env)
    env.control("app", "await-operation-hold", operationKey=key, point=point)
    attempts = env.sql(
        "SELECT handed_off_at FROM operation_attempt WHERE operation_key=%s", (key,)
    )
    assert any(row["handed_off_at"] is not None for row in attempts) == (
        point == "after-handoff"
    )
    assert not revoked(env)
    cancel(env)
    env.control("app", "release-operation", operationKey=key, point=point)
    env.until(
        lambda: env.sql("SELECT status FROM operation WHERE operation_key=%s", (key,))
        == [{"status": expected}]
    )
    env.control("app", "drain-work")
    assert len(revoked(env)) == int(point == "after-handoff")
    attempt_rows = env.sql(
        "SELECT attempt_no,handed_off_at FROM operation_attempt "
        "WHERE operation_key=%s",
        (key,),
    )
    assert sum(row["handed_off_at"] is not None for row in attempt_rows) == int(
        point == "after-handoff"
    )
    assert all(row["attempt_no"] == 0 for row in attempt_rows)
    assert not env.sql(
        "SELECT operation_key FROM operation WHERE kind IN "
        "('assignment-change','access-grant','guest-notice')"
    )
    assert env.sql("SELECT notice_id FROM mock_guest_notice") == [
        {"notice_id": "n-old"}
    ]


@pytest.mark.parametrize("late_result", ["pending", "timeout"])
def test_success_webhook_before_original_http_response(env, late_result):
    seed_arrival(env)
    env.control(
        "access", "hold-command-response", kind="access-grant", outcome=late_result
    )
    assert send(env, envelope(CASES[3])).status_code == 202
    proposed = env.until(
        lambda: env.sql(
            "SELECT change_id,proposal_id,expected_reservation_version "
            "FROM room_proposal WHERE status='pending'"
        )
    )
    (proposal,) = proposed
    path = "/api/v1/properties/p1/room-changes/{change_id}/proposals/{proposal_id}/approval".format(
        **proposal
    )
    assert (
        env.request(
            "app",
            "PUT",
            path,
            json={
                "expectedReservationVersion": proposal["expected_reservation_version"]
            },
        ).status_code
        == 201
    )
    (grant,) = env.until(
        lambda: env.sql(
            "SELECT operation_key FROM operation WHERE kind='access-grant' "
            "AND status='succeeded'"
        )
    )
    key = grant["operation_key"]
    env.control(
        "access", "release-command-response", operationKey=key, outcome=late_result
    )
    env.control("app", "drain-work")
    assert env.sql("SELECT status FROM operation WHERE operation_key=%s", (key,)) == [
        {"status": "succeeded"}
    ]
    assert (
        len(
            env.sql(
                "SELECT attempt_no FROM operation_attempt WHERE operation_key=%s",
                (key,),
            )
        )
        == 1
    )
    env.until(
        lambda: bool(
            env.sql("SELECT change_id FROM change_case WHERE stage='completed'")
        )
    )
    assert (
        len(env.sql("SELECT operation_key FROM operation WHERE kind='guest-notice'"))
        == 1
    )
    assert (
        len(
            env.sql(
                "SELECT notice_id FROM mock_guest_notice WHERE status='succeeded' "
                "AND room_id='1205'"
            )
        )
        == 1
    )


@pytest.mark.parametrize("interruption", ["cancel", "newer-check"])
def test_late_check_cannot_restore_ready_or_schedule_action(env, interruption):
    seed_arrival(env)
    env.sql("UPDATE mock_room_condition SET out_of_service=0 WHERE room_id='1203'")
    env.control("app", "hold-next-check", point="before-commit", reservationId="A")
    endpoint = "/api/v1/properties/p1/arrivals/A/readiness-checks"
    first = env.request(
        "app", "POST", endpoint, headers={"Idempotency-Key": "old-check"}
    )
    assert first.status_code == 201
    key = env.sql("SELECT check_id FROM readiness_check WHERE request_key='old-check'")[
        0
    ]["check_id"]
    env.control("app", "await-check-hold", checkId=key, point="before-commit")
    if interruption == "cancel":
        cancel(env)
        final = "excluded"
    else:
        env.sql(
            "UPDATE mock_room_condition SET inspected=0,source_version=9 "
            "WHERE property_id='p1' AND room_id='1203'"
        )
        second = env.request(
            "app", "POST", endpoint, headers={"Idempotency-Key": "new-check"}
        )
        assert second.status_code == 201
        env.until(
            lambda: bool(
                env.sql(
                    "SELECT check_id FROM readiness_check WHERE "
                    "request_key='new-check' AND status='completed' AND verdict='not-ready'"
                )
            )
        )
        alerts = env.until(
            lambda: env.sql(
                "SELECT a.room_id, a.assignee_id, a.priority FROM operation o "
                "JOIN mock_housekeeping_alert a USING (property_id, reservation_id, operation_key) "
                "WHERE o.property_id='p1' AND o.reservation_id='A' "
                "AND o.kind='housekeeping-alert' AND o.status='succeeded'"
            )
        )
        assert alerts == [
            {"room_id": "1203", "assignee_id": "staff", "priority": "urgent"}
        ]
        final = "not-ready"
    before = env.snapshot("operation", "mock_guest_notice")
    env.control("app", "release-check", checkId=key, point="before-commit")
    env.control("app", "drain-work")
    assert env.sql(
        "SELECT readiness FROM arrival WHERE property_id='p1' AND reservation_id='A'"
    ) == [{"readiness": final}]
    assert env.snapshot("operation", "mock_guest_notice") == before
    result = env.request(
        "app", "GET", "/api/v1/properties/p1/reservations/A/readiness-checks/" + key
    )
    assert result.status_code == 200
    if interruption == "cancel":
        assert (
            result.json()["status"] == "completed"
            and result.json()["readiness"] == "excluded"
        )
    else:
        assert (
            result.json()["status"] == "superseded" and "readiness" not in result.json()
        )
        assert (
            result.json()["supersededByCheckId"]
            == env.sql(
                "SELECT check_id FROM readiness_check WHERE request_key='new-check'"
            )[0]["check_id"]
        )
