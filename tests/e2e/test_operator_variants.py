"""운영자 상세 조회와 승인 거절의 DB 경계."""

import pytest

from test_operator import (
    C,
    Q,
    R,
    assert_invalidated,
    approval_fixture,
    arrival,
    call,
    check,
    proposal,
)


@pytest.mark.parametrize("variant", ["unassigned", "expired", "cancelled", "other-day"])
def test_u04_variants(env, variant):
    arrival(env)
    check(env)
    if variant == "unassigned":
        env.sql("UPDATE arrival SET room_id=NULL, readiness='not-ready'")
        env.sql(
            "UPDATE condition_observation SET status='unmet', reason_code='unassigned' WHERE condition_kind='assignment'"
        )
    elif variant == "expired":
        env.sql("UPDATE arrival SET readiness='not-ready'")
        env.sql(
            "UPDATE condition_observation SET status='unknown', reason_code='expired' WHERE condition_kind='housekeeping'"
        )
    elif variant == "cancelled":
        env.sql(
            "UPDATE arrival SET reservation_status='cancelled',readiness='excluded'"
        )
    else:
        env.sql(
            "UPDATE arrival SET check_in_date='2026-12-17',check_in_at='2026-12-17 07:00:00'"
        )
    if variant in ("unassigned", "expired"):
        env.sql("UPDATE readiness_check SET verdict='not-ready'")
    before = env.snapshot(
        "arrival", "condition_observation", "readiness_check", "operation"
    )
    response = call(env, "GET", R)
    if variant in ("cancelled", "other-day"):
        assert response.status_code == 404
    else:
        assert (
            response.status_code == 200 and response.json()["readiness"] == "not-ready"
        )
        conditions = response.json()["conditions"]
        if isinstance(conditions, dict):
            condition = conditions[
                "assignment" if variant == "unassigned" else "housekeeping"
            ]
        else:
            condition = next(
                row for row in conditions if row.get("reasonCode") == variant
            )
        assert condition["status"] == (
            "unmet" if variant == "unassigned" else "unknown"
        )
        if variant == "unassigned":
            assert response.json()["roomId"] is None
    assert (
        env.snapshot("arrival", "condition_observation", "readiness_check", "operation")
        == before
    )


@pytest.mark.parametrize(
    "variant,code",
    [
        ("version", "reservation-version-changed"),
        ("occupied", "proposal-unavailable"),
        ("withdrawn", "proposal-unavailable"),
        ("cancelled", "reservation-cancelled"),
    ],
)
def test_u09_rejected(env, variant, code):
    approval_fixture(env)
    if variant == "version":
        env.sql("UPDATE mock_reservation SET reservation_version=13")
    elif variant == "occupied":
        env.sql(
            """INSERT INTO mock_reservation SELECT property_id,'B',1,1,status,required_grade,
             check_in_at,check_in_date,check_out_date,observed_at FROM mock_reservation WHERE reservation_id='A'"""
        )
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
                VALUES ('p1','B','1205','2026-12-17','2026-12-18','import')"""
        )
    elif variant == "withdrawn":
        env.sql(
            "UPDATE mock_room_condition SET inspected=0, source_version=2 WHERE room_id='1205'"
        )
    else:
        env.sql("UPDATE mock_reservation SET status='cancelled'")
    before = env.snapshot(
        "proposal_approval", "operation", "mock_assignment", "mock_guest_notice"
    )
    res = call(env, "PUT", Q, json={"expectedReservationVersion": 12})
    assert res.status_code == 409 and res.json()["code"] == code
    assert_invalidated(env)
    assert (
        env.snapshot(
            "proposal_approval", "operation", "mock_assignment", "mock_guest_notice"
        )
        == before
    )


@pytest.mark.parametrize(
    "status",
    [
        "scheduled",
        "in-flight",
        "unknown",
        "succeeded",
        "transient-failure",
        "permanent-failure",
        "cancelled",
    ],
)
def test_u06_tc38_operation_status(env, status):
    arrival(env)
    proposal(env)
    env.sql(
        """INSERT INTO operation(operation_key,property_id,reservation_id,change_id,kind,basis_version,
        target_ref,request_json,status,created_at,updated_at)
        VALUES('k','p1','A','c1','access-grant',7,'1205','{}',%s,NOW(),NOW())""",
        (status,),
    )
    before = env.snapshot("change_case", "operation")
    res = call(env, "GET", C)
    assert res.status_code == 200
    assert [(x["kind"], x["status"]) for x in res.json()["operations"]] == [
        ("access-grant", status)
    ]
    assert env.snapshot("change_case", "operation") == before
