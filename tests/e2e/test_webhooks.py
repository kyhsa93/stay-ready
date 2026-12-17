"""H01-H04 and X05: webhook persistence, validation and replay via HTTP."""

import json
from copy import deepcopy

import pytest

ROOM = dict(roomId="1203", cleaned=True, inspected=True, outOfService=True)
BOOKING = dict(
    reservationId="A",
    reservationVersion=13,
    checkInAt="2026-12-16T16:00:00+09:00",
    checkInDate="2026-12-16",
    checkOutDate="2026-12-18",
)
GRANT = dict(grantId="g1", reservationId="A", roomId="1205", assignmentVersion=8)
CASES = [
    ("pms", "ReservationChanged", "A", dict(BOOKING, status="confirmed")),
    ("pms", "ReservationCancelled", "A", dict(BOOKING, status="cancelled")),
    (
        "pms",
        "AssignmentChanged",
        "A",
        dict(
            reservationId="A",
            reservationVersion=13,
            assignmentVersion=8,
            previousRoomId="1203",
            roomId="1205",
            checkInDate="2026-12-16",
            checkOutDate="2026-12-18",
        ),
    ),
    ("housekeeping", "RoomConditionChanged", "1203", ROOM),
    ("access", "AccessGrantPrepared", "g1", GRANT),
    ("access", "AccessGrantRevoked", "g1", GRANT),
    (
        "messaging",
        "GuestNoticeDispatched",
        "n1",
        dict(
            noticeId="n1",
            reservationId="A",
            roomId="1205",
            assignmentVersion=8,
            operationKey="k1",
            dispatchedAt=BOOKING["checkInAt"],
        ),
    ),
]


def envelope(case):
    producer, kind, source, payload = case
    return dict(
        eventId="e1",
        eventType=kind,
        schemaVersion=1,
        producer=producer,
        propertyId="p1",
        sourceId=source,
        sourceVersion=8,
        occurredAt=BOOKING["checkInAt"],
        data=deepcopy(payload),
    )


def send(env, body, actor=None):
    producer = body["producer"]
    return env.request(
        "app",
        "POST",
        "/api/v1/webhooks/" + producer,
        actor=actor or producer,
        json=body,
    )


@pytest.mark.parametrize("case", CASES, ids=[case[1] for case in CASES])
def test_webhook_durable_receipt_replay_and_conflict(env, case):
    body = envelope(case)
    result = send(env, body)
    assert result.status_code == 202
    assert result.json()["eventId"] == body["eventId"]
    rows = env.sql(
        "SELECT producer,event_id,property_id,event_type,envelope_json "
        "FROM event_inbox WHERE producer=%s AND event_id=%s",
        (case[0], "e1"),
    )
    assert len(rows) == 1
    stored = rows[0]["envelope_json"]
    assert (json.loads(stored) if isinstance(stored, (str, bytes)) else stored) == body
    before = env.snapshot("event_inbox")
    assert send(env, dict(reversed(list(body.items())))).status_code == 202
    assert send(env, dict(body, sourceVersion=9)).status_code == 409
    assert env.snapshot("event_inbox") == before


@pytest.mark.parametrize("case", CASES, ids=[case[1] for case in CASES])
@pytest.mark.parametrize(
    "variant,status",
    [
        ("valid-unversioned", 202),
        ("missing-time", 400),
        ("invalid-time", 400),
        ("wrong-site", 400),
        ("wrong-source", 400),
        ("unsupported-version", 400),
        ("unsupported-kind", 400),
        ("missing-token", 401),
        ("wrong-producer", 403),
    ],
)
def test_webhook_validation(env, case, variant, status):
    body = envelope(case)
    body["sourceVersion"] = None
    body["data"]["observedAt"] = body["occurredAt"]
    actor = case[0]
    if variant == "missing-time":
        del body["data"]["observedAt"]
    elif variant == "invalid-time":
        body["data"]["observedAt"] = "invalid"
    elif variant == "wrong-site":
        body["data"]["propertyId"] = "p2"
    elif variant == "wrong-source":
        body["sourceId"] = "unrelated"
    elif variant == "unsupported-version":
        body["schemaVersion"] = 99
    elif variant == "unsupported-kind":
        body["eventType"] = "Unknown"
    elif variant == "missing-token":
        actor = "unauthorized"
    elif variant == "wrong-producer":
        actor = "access" if actor != "access" else "pms"
    before = env.snapshot("event_inbox", "subscriber_receipt", "operation")
    assert send(env, body, actor).status_code == status
    if status == 202:
        assert (
            len(
                env.sql(
                    "SELECT event_id FROM event_inbox WHERE producer=%s AND event_id=%s",
                    (case[0], body["eventId"]),
                )
            )
            == 1
        )
    else:
        assert env.snapshot("event_inbox", "subscriber_receipt", "operation") == before


def seed_arrival(env):
    env.sql(
        "INSERT INTO mock_room VALUES ('p1','1203','1203','A'),('p1','1205','1205','A')"
    )
    env.sql(
        "INSERT INTO mock_reservation VALUES "
        "('p1','A',12,7,'confirmed','A','2026-12-16 07:00:00',"
        "'2026-12-16','2026-12-18','2026-12-16 06:30:00')"
    )
    env.sql(
        "INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin) "
        "VALUES ('p1','A','1203','2026-12-16','2026-12-18','import')"
    )
    env.sql(
        "INSERT INTO mock_room_condition VALUES "
        "('p1','1203',1,1,1,'staff',8,'2026-12-16 06:30:00'),"
        "('p1','1205',1,1,0,'staff',1,'2026-12-16 06:30:00')"
    )
    env.sql(
        "INSERT INTO mock_access_grant VALUES "
        "('p1','g-old','A',7,'1203','seed-grant',NULL,'2026-12-16 06:00:00',NULL,1)"
    )
    env.sql(
        "INSERT INTO mock_guest_notice VALUES "
        "('p1','seed-notice','A',7,'1203','initial','succeeded',NULL,"
        "'n-old','2026-12-16 06:00:00',1)"
    )
    env.sql(
        "INSERT INTO arrival(property_id,reservation_id,reservation_version,assignment_version,"
        "room_id,required_room_grade,check_in_at,check_in_date,check_out_date,"
        "reservation_status,readiness,priority) VALUES ('p1','A',12,7,'1203','A',"
        "'2026-12-16 07:00:00','2026-12-16','2026-12-18','confirmed','ready','normal')"
    )


@pytest.mark.parametrize(
    "approve", [False, True], ids=["X06-before-approval", "H01-H04-final"]
)
def test_fault_revokes_old_grant_while_operator_withholds_approval(env, approve):
    seed_arrival(env)
    before = env.snapshot("proposal_approval", "mock_assignment", "mock_guest_notice")
    assert send(env, envelope(CASES[3])).status_code == 202
    env.until(
        lambda: env.sql(
            "SELECT revoked_at FROM mock_access_grant WHERE "
            "property_id='p1' AND grant_id='g-old'"
        )[0]["revoked_at"]
        is not None
    )
    assert (
        env.snapshot("proposal_approval", "mock_assignment", "mock_guest_notice")
        == before
    )
    assert env.sql("SELECT grant_id FROM mock_access_grant WHERE property_id='p1'") == [
        {"grant_id": "g-old"}
    ]
    assert env.sql(
        "SELECT readiness,priority FROM arrival WHERE property_id='p1' "
        "AND reservation_id='A'"
    ) == [{"readiness": "not-ready", "priority": "urgent"}]
    assert (
        len(
            env.sql(
                "SELECT operation_key FROM operation WHERE kind='access-revocation' "
                "AND property_id='p1' AND reservation_id='A'"
            )
        )
        == 1
    )
    assert not env.sql(
        "SELECT operation_key FROM operation WHERE kind IN "
        "('access-grant','assignment-change','guest-notice')"
    )
    if approve:
        proposals = (
            "SELECT change_id,proposal_id FROM room_proposal WHERE status='pending'"
        )
        env.until(lambda: bool(env.sql(proposals)))
        (proposal,) = env.sql(proposals)
        path = (
            "/api/v1/properties/p1/room-changes/{change_id}/proposals/"
            "{proposal_id}/approval"
        ).format(**proposal)
        assert (
            env.request(
                "app", "PUT", path, json={"expectedReservationVersion": 12}
            ).status_code
            == 201
        )
        env.until(
            lambda: bool(
                env.sql("SELECT change_id FROM change_case WHERE stage='completed'")
            )
        )
        (arrival,) = env.sql(
            "SELECT room_id,assignment_version,readiness FROM arrival "
            "WHERE property_id='p1' AND reservation_id='A'"
        )
        assert arrival["room_id"] == "1205" and arrival["readiness"] == "ready"
        response = env.request("app", "GET", "/api/v1/properties/p1/arrivals/A")
        assert response.status_code == 200
        detail = response.json()
        assert (detail["roomId"], detail["readiness"]) == ("1205", "ready")
        version = arrival["assignment_version"]
        assert env.sql(
            "SELECT room_id FROM mock_assignment WHERE property_id='p1' "
            "AND reservation_id='A'"
        ) == [{"room_id": "1205"}]
        for table, condition in (
            ("mock_access_grant", "revoked_at IS NULL"),
            ("mock_guest_notice", "status='succeeded'"),
        ):
            assert env.sql(
                f"SELECT room_id FROM {table} WHERE property_id='p1' AND "
                f"reservation_id='A' AND assignment_version=%s AND {condition}",
                (version,),
            ) == [{"room_id": "1205"}]


def test_cancellation_and_late_reservation_update(env):
    seed_arrival(env)
    env.sql(
        "UPDATE mock_reservation SET status='cancelled',reservation_version=13 "
        "WHERE property_id='p1' AND reservation_id='A'"
    )
    cancelled = envelope(CASES[1])
    assert send(env, cancelled).status_code == 202
    env.until(
        lambda: bool(
            env.sql(
                "SELECT reservation_id FROM arrival WHERE "
                "reservation_status='cancelled' AND readiness='excluded'"
            )
        )
    )
    old = envelope(CASES[0])
    old.update(eventId="old", sourceVersion=7)
    old["data"]["reservationVersion"] = 12
    assert send(env, old).status_code == 202
    env.until(
        lambda: len(
            env.sql(
                "SELECT subscriber FROM subscriber_receipt WHERE "
                "producer='pms' AND event_id='old'"
            )
        )
        == 2
    )
    assert env.sql(
        "SELECT reservation_version,readiness FROM arrival WHERE property_id='p1' "
        "AND reservation_id='A'"
    ) == [{"reservation_version": 13, "readiness": "excluded"}]
    assert not env.sql("SELECT operation_key FROM operation WHERE status='scheduled'")


def test_independent_fanout_after_subscriber_interruption(env):
    seed_arrival(env)
    env.control("app", "pause-subscriber", subscriber="room-change")
    fault = envelope(CASES[3])
    assert send(env, fault).status_code == 202
    env.until(
        lambda: env.sql(
            "SELECT subscriber FROM subscriber_receipt WHERE "
            "producer='housekeeping' AND event_id='e1'"
        )
        == [{"subscriber": "readiness"}]
    )
    assert send(env, fault).status_code == 202
    env.control("app", "resume-subscriber", subscriber="room-change")
    env.until(
        lambda: len(
            env.sql(
                "SELECT subscriber FROM subscriber_receipt WHERE "
                "producer='housekeeping' AND event_id='e1'"
            )
        )
        == 2
    )
    assert (
        len(
            env.sql(
                "SELECT event_id FROM event_inbox WHERE producer='housekeeping' AND event_id='e1'"
            )
        )
        == 1
    )


@pytest.mark.parametrize(
    "failure,status", [("inbox-storage", 503), ("rate-limit", 429)]
)
def test_rejected_delivery_then_recovery(env, failure, status):
    body = envelope(CASES[3])
    env.control("app", "fail-next-webhook", failure=failure, producer="housekeeping")
    assert send(env, body).status_code == status
    assert not env.sql("SELECT event_id FROM event_inbox WHERE event_id='e1'")
    assert send(env, body).status_code == 202
    assert len(env.sql("SELECT event_id FROM event_inbox WHERE event_id='e1'")) == 1


@pytest.mark.parametrize("case", CASES, ids=[case[1] for case in CASES])
@pytest.mark.parametrize(
    "malformation",
    ["broken-json", "duplicate-key", "missing-required", "site-forbidden"],
)
def test_wire_validation_preserves_database(env, case, malformation):
    body = envelope(case)
    expected = 400
    if malformation == "missing-required":
        del body["data"][next(iter(body["data"]))]
    elif malformation == "site-forbidden":
        body["propertyId"] = "p2"
        expected = 403
    raw = json.dumps(body)
    if malformation == "duplicate-key":
        raw = '{"eventId":"e1",' + raw[1:]
    elif malformation == "broken-json":
        raw = raw[:-1]
    before = env.snapshot("event_inbox", "subscriber_receipt", "operation")
    response = env.request(
        "app",
        "POST",
        "/api/v1/webhooks/" + case[0],
        actor=case[0],
        data=raw,
        headers={"Content-Type": "application/json"},
    )
    assert response.status_code == expected
    assert env.snapshot("event_inbox", "subscriber_receipt", "operation") == before


def test_event_id_scoped_to_producer(env):
    for case in (CASES[0], CASES[3]):
        assert send(env, envelope(case)).status_code == 202
    assert env.sql(
        "SELECT producer FROM event_inbox WHERE event_id='e1' ORDER BY producer"
    ) == [{"producer": "housekeeping"}, {"producer": "pms"}]


def test_stale_unversioned_room_fact_reads_current_state(env):
    seed_arrival(env)
    env.sql(
        "UPDATE mock_room_condition SET out_of_service=0,source_version=9 "
        "WHERE property_id='p1' AND room_id='1203'"
    )
    fault = envelope(CASES[3])
    fault["sourceVersion"] = None
    fault["data"]["observedAt"] = "2026-12-15T00:00:00+09:00"
    assert send(env, fault).status_code == 202
    env.until(
        lambda: len(
            env.sql(
                "SELECT subscriber FROM subscriber_receipt WHERE "
                "producer='housekeeping' AND event_id='e1'"
            )
        )
        == 2
    )
    assert env.sql(
        "SELECT readiness FROM arrival WHERE property_id='p1' AND reservation_id='A'"
    ) == [{"readiness": "ready"}]
    assert not env.sql(
        "SELECT operation_key FROM operation WHERE kind='access-revocation'"
    )


def seed_approved_change(env):
    env.sql(
        "INSERT INTO readiness_problem(problem_id,property_id,reservation_id,target_key,reason_code,opened_at) "
        "VALUES ('problem','p1','A','1203','fault',UTC_TIMESTAMP())"
    )
    env.sql(
        "INSERT INTO change_case(change_id,property_id,reservation_id,problem_id,original_room_id,stage,"
        "created_at,updated_at) VALUES ('change','p1','A','problem','1203','awaiting-confirmations',"
        "UTC_TIMESTAMP(),UTC_TIMESTAMP())"
    )
    env.sql(
        "INSERT INTO room_proposal(proposal_id,change_id,room_id,room_label,expected_reservation_version,"
        "check_in_date,check_out_date,proposed_at,status) VALUES "
        "('q','change','1205','1205',12,'2026-12-16','2026-12-18',UTC_TIMESTAMP(),'approved')"
    )
    env.sql("INSERT INTO proposal_approval VALUES ('q','operator',UTC_TIMESTAMP())")
    for key, kind, version, target, request in (
        (
            "k-pms",
            "assignment-change",
            12,
            "q",
            dict(
                expectedReservationVersion=12,
                proposalId="q",
                roomId="1205",
                checkInDate="2026-12-16",
                checkOutDate="2026-12-18",
            ),
        ),
        (
            "k-revoke",
            "access-revocation",
            7,
            "g-old",
            dict(
                reservationId="A", assignmentVersion=7, roomId="1203", grantId="g-old"
            ),
        ),
    ):
        env.sql(
            "INSERT INTO operation(operation_key,property_id,reservation_id,change_id,kind,"
            "basis_version,target_ref,request_json,status,created_at,updated_at) VALUES "
            "(%s,'p1','A','change',%s,%s,%s,%s,'in-flight',UTC_TIMESTAMP(),UTC_TIMESTAMP())",
            (key, kind, version, target, json.dumps(request)),
        )
        env.sql(
            "INSERT INTO operation_attempt(operation_key,attempt_no,status,scheduled_at,handed_off_at) "
            "VALUES (%s,0,'in-flight',UTC_TIMESTAMP(),UTC_TIMESTAMP())",
            (key,),
        )


@pytest.mark.parametrize("first", ["pms", "access"])
def test_confirmation_order_gates_new_grant(env, first):
    seed_arrival(env)
    seed_approved_change(env)
    env.control("app", "pause-dispatch")
    for index, service in enumerate((first, "access" if first == "pms" else "pms")):
        if service == "pms":
            env.sql(
                "DELETE FROM mock_assignment WHERE property_id='p1' AND reservation_id='A'"
            )
            env.sql(
                "INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin) "
                "VALUES ('p1','A','1205','2026-12-16','2026-12-18','approved')"
            )
            env.sql(
                "UPDATE mock_reservation SET reservation_version=13,assignment_version=8 "
                "WHERE property_id='p1' AND reservation_id='A'"
            )
            body = envelope(CASES[2])
            body["data"]["operationKey"] = "k-pms"
            key = "k-pms"
        else:
            env.sql(
                "UPDATE mock_access_grant SET revoked_at=UTC_TIMESTAMP(),revoke_key='k-revoke' "
                "WHERE property_id='p1' AND grant_id='g-old'"
            )
            body = envelope(CASES[5])
            body.update(sourceId="g-old")
            body["data"].update(
                grantId="g-old",
                roomId="1203",
                assignmentVersion=7,
                operationKey="k-revoke",
            )
            key = "k-revoke"
        assert send(env, body).status_code == 202
        env.until(
            lambda: bool(
                env.sql(
                    "SELECT operation_key FROM operation WHERE operation_key=%s "
                    "AND status='succeeded'",
                    (key,),
                )
            )
        )
        grants = "SELECT operation_key FROM operation WHERE change_id='change' AND kind='access-grant'"
        if index == 0:
            assert not env.sql(grants)
        else:
            env.until(lambda: len(env.sql(grants)) == 1)
        assert not env.sql(
            "SELECT operation_key FROM operation WHERE change_id='change' AND kind='guest-notice'"
        )


def send_old_grant_revocation(env):
    return env.request(
        "access",
        "PUT",
        "/api/v1/properties/p1/access-revocations/k-revoke",
        actor="worker",
        json=dict(
            reservationId="A", assignmentVersion=7, roomId="1203", grantId="g-old"
        ),
    )


@pytest.mark.parametrize("failure", ["rate-limit", "drop-ack-after-inbox-commit"])
def test_sender_retries_original_outbox_event(env, failure):
    seed_arrival(env)
    env.control(
        "app",
        "fail-next-webhook",
        producer="access",
        failure=failure,
        retryAfterSeconds=10,
    )
    assert send_old_grant_revocation(env).status_code == 201
    outbox = (
        "SELECT event_id,envelope_json,delivery_attempts,delivered_at FROM event_outbox "
        "WHERE producer='access' AND event_type='AccessGrantRevoked'"
    )
    env.until(lambda: bool(env.sql(outbox + " AND delivery_attempts>=1")))
    (event,) = env.sql(outbox)
    assert event["delivery_attempts"] == 1
    assert event["delivered_at"] is None
    if failure == "rate-limit":
        env.control("access", "advance-clock", seconds=9)
        assert env.sql(outbox)[0]["delivery_attempts"] == 1
        assert not env.sql("SELECT event_id FROM event_inbox WHERE producer='access'")
        env.control("access", "advance-clock", seconds=1)
    else:
        assert (
            len(env.sql("SELECT event_id FROM event_inbox WHERE producer='access'"))
            == 1
        )
        env.control("access", "advance-clock", seconds=60)
    env.until(
        lambda: bool(
            env.sql(outbox + " AND delivery_attempts>=2 AND delivered_at IS NOT NULL")
        )
    )
    (final,) = env.sql(outbox)
    assert final["delivery_attempts"] == 2
    assert (event["event_id"], event["envelope_json"]) == (
        final["event_id"],
        final["envelope_json"],
    )
    envelope = json.loads(final["envelope_json"])
    (source,) = env.sql(
        "SELECT grant_id,source_version FROM mock_access_grant "
        "WHERE property_id='p1' AND revoke_key='k-revoke'"
    )
    assert envelope["sourceId"] == source["grant_id"]
    assert envelope["sourceVersion"] == source["source_version"]
    assert envelope["eventId"] == final["event_id"]
    received = env.sql("SELECT event_id FROM event_inbox WHERE producer='access'")
    assert received == [{"event_id": event["event_id"]}]
    env.until(
        lambda: len(
            env.sql(
                "SELECT subscriber FROM subscriber_receipt WHERE producer='access' "
                "AND event_id=%s",
                (event["event_id"],),
            )
        )
        == 2
    )
    assert (
        len(
            env.sql(
                "SELECT grant_id FROM mock_access_grant WHERE revoke_key='k-revoke'"
            )
        )
        == 1
    )


def test_rolled_back_source_change_never_delivered(env):
    seed_arrival(env)
    before = env.snapshot(
        "mock_access_grant", "event_outbox", "event_inbox", "subscriber_receipt"
    )
    env.control("access", "rollback-next-effect", operationKey="k-revoke")
    assert send_old_grant_revocation(env).status_code == 201
    env.until(
        lambda: bool(
            env.sql(
                "SELECT operation_key FROM mock_command_receipt WHERE "
                "operation_key='k-revoke' AND status='failed'"
            )
        )
    )
    assert env.snapshot(*before.keys()) == before


def test_webhook_seed_integrity(env):
    seed_arrival(env)
    seed_approved_change(env)
    assert env.sql(
        "SELECT operation_key FROM operation WHERE change_id='change' "
        "ORDER BY operation_key"
    ) == [{"operation_key": "k-pms"}, {"operation_key": "k-revoke"}]
    assert env.sql(
        "SELECT room_id,assignment_version FROM arrival WHERE property_id='p1' "
        "AND reservation_id='A'"
    ) == [{"room_id": "1203", "assignment_version": 7}]
    assert env.sql(
        "SELECT notice_id FROM mock_guest_notice WHERE property_id='p1' "
        "AND status='succeeded'"
    ) == [{"notice_id": "n-old"}]
    assert env.sql(
        "SELECT operation_key FROM operation_attempt WHERE attempt_no=0 "
        "AND status='in-flight' AND handed_off_at IS NOT NULL AND finished_at IS NULL "
        "ORDER BY operation_key"
    ) == [{"operation_key": "k-pms"}, {"operation_key": "k-revoke"}]
