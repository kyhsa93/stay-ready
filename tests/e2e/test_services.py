"""HTTP contracts for mock source reads and idempotent service commands."""

from concurrent.futures import ThreadPoolExecutor

import pytest

P = "/api/v1/properties/p1"
READS = [
    ("pms", "/reservations", {"arrivalDate": "2026-12-16"}, "mock_reservation"),
    ("pms", "/reservations/A", {}, "mock_reservation"),
    (
        "pms",
        "/available-rooms",
        {
            "grade": "standard",
            "checkInDate": "2026-12-16",
            "checkOutDate": "2026-12-18",
        },
        "mock_room",
    ),
    ("housekeeping", "/rooms/1203/condition", {}, "mock_room_condition"),
    ("access", "/grants", {"reservationId": "A"}, "mock_access_grant"),
    (
        "messaging",
        "/notices",
        {"reservationId": "A", "assignmentVersion": 7},
        "mock_guest_notice",
    ),
]
COMMANDS = [
    (
        "app",
        "/readiness-checks/b1",
        {"localDate": "2026-12-16"},
        "scheduled_property_check",
    ),
    (
        "pms",
        "/reservations/A/assignment-changes/k1",
        {
            "expectedReservationVersion": 12,
            "proposalId": "q1",
            "roomId": "1205",
            "checkInDate": "2026-12-16",
            "checkOutDate": "2026-12-18",
        },
        "mock_assignment",
    ),
    (
        "access",
        "/access-revocations/k2",
        {
            "reservationId": "A",
            "assignmentVersion": 7,
            "roomId": "1203",
            "grantId": "g-old",
        },
        "mock_access_grant",
    ),
    (
        "access",
        "/access-grants/k3",
        {
            "reservationId": "A",
            "assignmentVersion": 8,
            "roomId": "1205",
            "checkInDate": "2026-12-16",
            "checkOutDate": "2026-12-18",
        },
        "mock_access_grant",
    ),
    (
        "messaging",
        "/guest-notices/k4",
        {
            "reservationId": "A",
            "assignmentVersion": 8,
            "roomId": "1205",
            "noticeKind": "room-change",
        },
        "mock_guest_notice",
    ),
    (
        "housekeeping",
        "/housekeeping-alerts/k5",
        {
            "problemId": "delay-1",
            "reservationId": "A",
            "roomId": "1203",
            "priority": "urgent",
            "checkInAt": "2026-12-16T16:00:00+09:00",
        },
        "mock_housekeeping_alert",
    ),
]


def seed(env, version=7):
    for room in ("1203", "1205"):
        env.sql("INSERT INTO mock_room VALUES ('p1',%s,%s,'standard')", (room, room))
        env.sql(
            "INSERT INTO mock_room_condition VALUES ('p1',%s,1,1,0,'staff',1,UTC_TIMESTAMP())",
            (room,),
        )
    env.sql(
        "INSERT INTO mock_reservation VALUES ('p1','A',12,%s,'confirmed','standard','2026-12-16 07:00:00','2026-12-16','2026-12-18',UTC_TIMESTAMP())",
        (version,),
    )
    env.sql(
        "INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin) VALUES ('p1','A',%s,'2026-12-16','2026-12-18','import')",
        ("1205" if version == 8 else "1203",),
    )
    env.sql(
        "INSERT INTO mock_access_grant(property_id,grant_id,reservation_id,assignment_version,room_id,prepare_key,prepared_at,source_version) VALUES ('p1','g-old','A',7,'1203','old',UTC_TIMESTAMP(),1)"
    )


def seed_initial_notice(env):
    env.sql(
        """INSERT INTO mock_guest_notice(
            property_id,operation_key,reservation_id,assignment_version,room_id,
            notice_kind,status,notice_id,dispatched_at,source_version)
        VALUES ('p1','seed-notice','A',7,'1203','initial','succeeded',
                'n-old',UTC_TIMESTAMP(),1)"""
    )


@pytest.mark.parametrize("service,path,params,table", READS)
def test_source_read(env, service, path, params, table):
    seed(env)
    before = env.snapshot(table)
    response = env.request(service, "GET", P + path, actor="worker", params=params)
    assert response.status_code == 200, response.text
    body = response.json()
    assert "sourceVersion" in body and body["observedAt"]
    if path.endswith("/condition"):
        assert (
            body["assigneeId"] == "staff"
            and body["cleaned"]
            and body["inspected"]
            and not body["outOfService"]
        )
    elif path.endswith("/A"):
        assert body["assignmentVersion"] == 7 and body["reservationVersion"] == 12
    else:
        assert body["snapshotId"] and body["nextCursor"] is None
        expected = {
            "/reservations": ("id", ["A"]),
            "/available-rooms": ("roomId", ["1205"]),
            "/grants": ("grantId", ["g-old"]),
            "/notices": ("noticeId", []),
        }
        field, values = expected[path]
        assert [row[field] for row in body["items"]] == values
    assert env.snapshot(table) == before


def assert_effect(env, service, path, attempt):
    import json

    effects = {
        "/readiness-checks/b1": "SELECT status FROM scheduled_property_check WHERE property_id='p1' AND check_id='b1' AND status='succeeded'",
        "/reservations/A/assignment-changes/k1": "SELECT room_id FROM mock_assignment WHERE property_id='p1' AND reservation_id='A' AND room_id='1205' AND starts_on='2026-12-16' AND ends_on='2026-12-18'",
        "/access-revocations/k2": "SELECT grant_id FROM mock_access_grant WHERE property_id='p1' AND grant_id='g-old' AND revoke_key='k2' AND revoked_at IS NOT NULL",
        "/access-grants/k3": "SELECT grant_id FROM mock_access_grant WHERE property_id='p1' AND room_id='1205' AND assignment_version=8 AND prepare_key='k3'",
        "/guest-notices/k4": "SELECT notice_id FROM mock_guest_notice WHERE property_id='p1' AND room_id='1205' AND assignment_version=8 AND operation_key='k4' AND status='succeeded' AND dispatched_at IS NOT NULL",
        "/housekeeping-alerts/k5": "SELECT operation_key FROM mock_housekeeping_alert WHERE property_id='p1' AND problem_id='delay-1' AND assignee_id='staff' AND priority='urgent' AND operation_key='k5'",
    }
    records = env.sql(effects[path])
    assert len(records) == 1

    if service == "app":
        assert_one_batch_generation(env)
        return
    key = path.split("/")[-1]
    (receipt,) = env.sql(
        "SELECT last_attempt_no, result_json FROM mock_command_receipt WHERE property_id='p1' AND service=%s AND operation_key=%s AND status='succeeded'",
        (service, key),
    )
    assert receipt["last_attempt_no"] == attempt
    result = json.loads(receipt["result_json"])
    if service == "pms":
        (state,) = env.sql(
            "SELECT reservation_version, assignment_version FROM mock_reservation WHERE property_id='p1' AND reservation_id='A'"
        )
        assert result["roomId"] == "1205"
        assert result["reservationVersion"] == state["reservation_version"] > 12
        assert result["assignmentVersion"] == state["assignment_version"] > 7
    elif service == "access":
        assert result["grantId"] == records[0]["grant_id"]
    elif service == "messaging":
        assert result["noticeId"] == records[0]["notice_id"]
    events = {
        "k1": "AssignmentChanged",
        "k2": "AccessGrantRevoked",
        "k3": "AccessGrantPrepared",
        "k4": "GuestNoticeDispatched",
    }
    if key in events:
        assert env.sql(
            "SELECT event_type FROM event_outbox WHERE producer=%s AND property_id='p1' AND JSON_UNQUOTE(JSON_EXTRACT(envelope_json,'$.data.operationKey'))=%s",
            (service, key),
        ) == [{"event_type": events[key]}]


def assert_one_batch_generation(env):
    assert env.sql(
        "SELECT reservation_id,generation,status FROM readiness_check WHERE property_id='p1' AND trigger_kind='scheduled'"
    ) == [{"reservation_id": "A", "generation": 1, "status": "completed"}]
    assert env.sql(
        "SELECT check_generation FROM arrival WHERE property_id='p1' AND reservation_id='A'"
    ) == [{"check_generation": 1}]
    rows = env.sql(
        "SELECT o.condition_kind FROM condition_observation o JOIN readiness_check c USING(check_id) WHERE c.property_id='p1' AND c.reservation_id='A' AND c.generation=1"
    )
    assert sorted(r["condition_kind"] for r in rows) == [
        "access",
        "assignment",
        "housekeeping",
        "notice",
        "reservation",
    ]


def command_snapshot(env, table):
    if table == "scheduled_property_check":
        tables = (table, "readiness_check", "condition_observation", "arrival")
    else:
        tables = tuple(
            sorted(
                {
                    table,
                    "mock_reservation",
                    "mock_assignment",
                    "mock_guest_notice",
                    "mock_housekeeping_alert",
                    "mock_access_grant",
                    "mock_command_receipt",
                }
            )
        )
    state = env.snapshot(*tables, "event_outbox")
    fields = (
        "producer",
        "event_id",
        "property_id",
        "event_type",
        "envelope_json",
        "created_at",
    )
    state["event_outbox"] = [
        tuple(row[key] for key in fields)
        for row in state["event_outbox"]
        if table == "scheduled_property_check"
        or row["producer"] in {"pms", "housekeeping", "access", "messaging"}
    ]
    return state


def command_body(response, path):
    data = response.json()
    assert data["id"] == path.rsplit("/", 1)[1]
    assert data["updatedAt"]
    assert data["status"] in {"pending", "succeeded", "failed"}
    return data


@pytest.mark.parametrize("service,path,body,table", COMMANDS)
def test_command_concurrent_replay(env, service, path, body, table):
    seed(env, body.get("assignmentVersion", 7))
    if service == "app":
        seed_initial_notice(env)
    url = P + path

    def put(_):
        return env.request(service, "PUT", url, actor="worker", json=body)

    with ThreadPoolExecutor(max_workers=2) as pool:
        responses = list(pool.map(put, range(2)))
    assert sorted(r.status_code for r in responses) == [200, 201]
    created = next(r for r in responses if r.status_code == 201)
    from urllib.parse import urljoin

    assert urljoin(created.url, created.headers["Location"]) == created.url
    command_body(created, path)

    def success():
        response = env.request(service, "GET", url, actor="worker")
        assert response.status_code == 200
        return command_body(response, path)["status"] == "succeeded"

    env.until(success)
    assert_effect(env, service, path, 0)
    before = command_snapshot(env, table)
    assert put(None).status_code == 200
    assert command_snapshot(env, table) == before
    changed = dict(body)
    field = next(key for key in ("localDate", "roomId") if key in changed)
    changed[field] = "2026-12-17" if field == "localDate" else "other-room"
    assert (
        env.request(service, "PUT", url, actor="worker", json=changed).status_code
        == 409
    )
    assert command_snapshot(env, table) == before
    if service != "app":
        receipts = env.sql(
            "SELECT status,last_attempt_no FROM mock_command_receipt WHERE service=%s AND property_id='p1' AND operation_key=%s",
            (service, path.split("/")[-1]),
        )
        assert receipts == [{"status": "succeeded", "last_attempt_no": 0}]
        assert (
            env.request(
                service, "PUT", url + "/retry-attempts/1", actor="worker"
            ).status_code
            == 409
        )


@pytest.mark.parametrize("service,path,body,table", COMMANDS)
@pytest.mark.parametrize("actor", ["unauthorized", "invalid"])
def test_command_requires_credentials(env, service, path, body, table, actor):
    before = env.snapshot(table, "mock_command_receipt", "event_outbox")
    assert (
        env.request(service, "PUT", P + path, actor=actor, json=body).status_code == 401
    )
    assert env.snapshot(table, "mock_command_receipt", "event_outbox") == before


@pytest.mark.parametrize("service,path,body,table", COMMANDS[1:])
def test_missing_retry_resource(env, service, path, body, table):
    before = env.snapshot(table, "mock_command_receipt", "event_outbox")
    assert (
        env.request(
            service, "PUT", P + path + "/retry-attempts/1", actor="worker"
        ).status_code
        == 404
    )
    assert env.snapshot(table, "mock_command_receipt", "event_outbox") == before


@pytest.mark.parametrize("service,path,body,table", COMMANDS[1:])
@pytest.mark.parametrize("prior,retryable", [("pending", None), ("failed", 0)])
def test_retry_rejected_without_side_effect(
    env, service, path, body, table, prior, retryable
):
    import json

    failure = {"reasonCode": "invalid-target"} if prior == "failed" else None
    seed(env)
    env.sql(
        """INSERT INTO mock_command_receipt(service,property_id,operation_key,request_json,status,retryable,result_json,updated_at)
               VALUES (%s,'p1',%s,%s,%s,%s,%s,UTC_TIMESTAMP())""",
        (
            service,
            path.split("/")[-1],
            json.dumps(body),
            prior,
            retryable,
            json.dumps(failure) if failure else None,
        ),
    )
    before = env.snapshot(table, "mock_command_receipt", "event_outbox")
    lookup = env.request(service, "GET", P + path, actor="worker")
    assert lookup.status_code == 200
    data = command_body(lookup, path)
    assert data["status"] == prior and data["lastAttemptNo"] == 0
    if failure:
        assert (
            data["reasonCode"] == failure["reasonCode"] and data["retryable"] is False
        )
    response = env.request(
        service, "PUT", P + path + "/retry-attempts/1", actor="worker"
    )
    assert response.status_code == 409, response.text
    assert env.snapshot(table, "mock_command_receipt", "event_outbox") == before


def test_housekeeping_recurrence(env):
    service, path, first, _ = COMMANDS[-1]
    seed(env)
    second = dict(first, problemId="delay-2")
    for url, payload, expected in [
        (path, first, 201),
        (path, first, 200),
        ("/housekeeping-alerts/k6", second, 201),
        (path, second, 409),
    ]:
        response = env.request(service, "PUT", P + url, actor="worker", json=payload)
        assert response.status_code == expected, response.text
    expected_rows = [
        {"problem_id": "delay-1", "operation_key": "k5"},
        {"problem_id": "delay-2", "operation_key": "k6"},
    ]
    env.until(
        lambda: env.sql(
            "SELECT problem_id,operation_key FROM mock_housekeeping_alert WHERE property_id='p1' ORDER BY problem_id"
        )
        == expected_rows
    )


@pytest.mark.parametrize("service,path,body,table", COMMANDS[1:])
def test_retry_only_next_number_and_one_execution(env, service, path, body, table):
    import json

    seed(env, body.get("assignmentVersion", 7))
    key = path.split("/")[-1]
    env.sql(
        """INSERT INTO mock_command_receipt(service,property_id,operation_key,request_json,status,retryable,updated_at)
               VALUES (%s,'p1',%s,%s,'failed',1,UTC_TIMESTAMP())""",
        (service, key, json.dumps(body)),
    )
    before = env.snapshot(table, "mock_command_receipt", "event_outbox")

    def submit(n):
        return env.request(
            service, "PUT", P + path + "/retry-attempts/" + str(n), actor="worker"
        )

    assert submit(2).status_code == 409
    assert env.snapshot(table, "mock_command_receipt", "event_outbox") == before
    with ThreadPoolExecutor(max_workers=2) as pool:
        assert sorted(r.status_code for r in pool.map(submit, [1, 1])) == [200, 201]
    env.until(
        lambda: env.sql(
            "SELECT status,last_attempt_no FROM mock_command_receipt WHERE service=%s AND property_id='p1' AND operation_key=%s",
            (service, key),
        )
        == [{"status": "succeeded", "last_attempt_no": 1}]
    )
    assert_effect(env, service, path, 1)
    before = env.snapshot(table, "mock_command_receipt")
    assert submit(1).status_code == 200 and submit(2).status_code == 409
    assert env.snapshot(table, "mock_command_receipt") == before
    assert_effect(env, service, path, 1)


@pytest.mark.parametrize("service,path,body,table", COMMANDS[1:])
def test_second_retry_after_two_transient_failures(env, service, path, body, table):
    seed(env, body.get("assignmentVersion", 7))
    key = path.rsplit("/", 1)[1]
    url = P + path

    def lookup():
        response = env.request(service, "GET", url, actor="worker")
        assert response.status_code == 200
        return command_body(response, path)

    def effects_without_receipt():
        state = command_snapshot(env, table)
        state.pop("mock_command_receipt")
        return state

    original = effects_without_receipt()
    for attempt in (0, 1):
        env.control(
            service,
            "fail-command-execution",
            operationKey=key,
            attemptNo=attempt,
            retryable=True,
        )
        target = url if attempt == 0 else url + "/retry-attempts/1"
        response = env.request(
            service, "PUT", target, actor="worker", json=body if attempt == 0 else None
        )
        assert response.status_code == 201

        def failed():
            state = lookup()
            return (
                state["status"] == "failed"
                and state["lastAttemptNo"] == attempt
                and state["retryable"] is True
                and bool(state["reasonCode"])
            )

        env.until(failed)
        assert env.sql(
            "SELECT last_attempt_no FROM mock_command_receipt WHERE property_id='p1' AND service=%s AND operation_key=%s AND status='failed' AND retryable=1",
            (service, key),
        ) == [{"last_attempt_no": attempt}]
        assert effects_without_receipt() == original
    retry = url + "/retry-attempts/2"
    assert env.request(service, "PUT", retry, actor="worker").status_code == 201
    env.until(lambda: lookup()["status"] == "succeeded")
    assert lookup()["lastAttemptNo"] == 2
    assert_effect(env, service, path, 2)
    before = command_snapshot(env, table)
    assert env.request(service, "PUT", retry, actor="worker").status_code == 200
    assert command_snapshot(env, table) == before
    assert_effect(env, service, path, 2)


@pytest.mark.parametrize("service,path,params,table", READS)
def test_source_unavailable(env, service, path, params, table):
    seed(env)
    before = env.snapshot(table)
    env.control(service, "fail-next", method="GET", path=P + path, status=503)
    assert (
        env.request(service, "GET", P + path, params=params, actor="worker").status_code
        == 503
    )
    assert env.snapshot(table) == before


@pytest.mark.parametrize("service,path,params,table", [READS[i] for i in (0, 2, 4, 5)])
@pytest.mark.parametrize(
    "bad", [{"limit": 0}, {"limit": 101}, {"cursor": "not-a-cursor"}]
)
def test_bad_source_paging(env, service, path, params, table, bad):
    before = env.snapshot(table)
    response = env.request(
        service, "GET", P + path, params={**params, **bad}, actor="worker"
    )
    assert response.status_code == 400, response.text
    assert env.snapshot(table) == before


@pytest.mark.parametrize("service,path,body,table", COMMANDS)
def test_status_missing(env, service, path, body, table):
    seed(env, body.get("assignmentVersion", 7))
    before = env.snapshot(table, "event_outbox")
    assert env.request(service, "GET", P + path, actor="worker").status_code == 404
    assert env.snapshot(table, "event_outbox") == before
    assert (
        env.request(service, "PUT", P + path, actor="worker", json=body).status_code
        == 201
    )


def test_snapshot_expired_and_refresh(env):
    seed(env)
    env.sql(
        """INSERT INTO mock_access_grant(property_id,grant_id,reservation_id,assignment_version,room_id,prepare_key,prepared_at,source_version)
             VALUES ('p1','g-2','A',7,'1203','other',UTC_TIMESTAMP(),1)"""
    )
    path = P + "/grants"

    def get(cursor=None):
        params = {"reservationId": "A", "limit": 1}
        if cursor is not None:
            params["cursor"] = cursor
        return env.request("access", "GET", path, actor="worker", params=params)

    first = get()
    assert first.status_code == 200 and first.json()["nextCursor"]
    env.control("access", "expire-snapshot", snapshotId=first.json()["snapshotId"])
    expired = get(first.json()["nextCursor"])
    assert expired.status_code == 409 and expired.json()["code"] == "snapshot-expired"
    fresh = get().json()
    last = get(fresh["nextCursor"]).json()
    assert (
        fresh["snapshotId"] != first.json()["snapshotId"]
        and last["snapshotId"] == fresh["snapshotId"]
    )
    assert last["nextCursor"] is None
    assert {r["grantId"] for r in fresh["items"] + last["items"]} == {"g-2", "g-old"}


@pytest.mark.parametrize("service,path,body,table", COMMANDS)
def test_response_lost_after_acceptance(env, service, path, body, table):
    import requests

    seed(env, body.get("assignmentVersion", 7))
    if service == "app":
        seed_initial_notice(env)
    env.control(service, "drop-response-after-commit", method="PUT", path=P + path)
    with pytest.raises((requests.ConnectionError, requests.Timeout)):
        env.request(service, "PUT", P + path, actor="worker", json=body)

    def committed():
        response = env.request(service, "GET", P + path, actor="worker")
        assert response.status_code == 200
        return command_body(response, path)["status"] == "succeeded"

    env.until(committed)
    assert_effect(env, service, path, 0)
    before = command_snapshot(env, table)
    lookup = env.request(service, "GET", P + path, actor="worker")
    assert lookup.status_code == 200
    result = command_body(lookup, path)
    assert result["status"] == "succeeded"
    if service != "app":
        import json

        assert result["lastAttemptNo"] == 0
        (receipt,) = env.sql(
            "SELECT result_json FROM mock_command_receipt WHERE service=%s AND property_id='p1' AND operation_key=%s",
            (service, result["id"]),
        )
        for field in {
            "pms": ["roomId", "assignmentVersion", "reservationVersion"],
            "access": ["grantId"],
            "messaging": ["noticeId"],
            "housekeeping": [],
        }[service]:
            assert result[field] == json.loads(receipt["result_json"])[field]
    replay = env.request(service, "PUT", P + path, actor="worker", json=body)
    assert replay.status_code == 200
    actual = command_body(replay, path)
    for field in result.keys() - {"lastAttemptNo"}:
        assert actual[field] == result[field]
    assert command_snapshot(env, table) == before
    assert_effect(env, service, path, 0)


@pytest.mark.parametrize(
    "service,path,bad,table",
    [
        ("pms", "/reservations", {"arrivalDate": "yesterday"}, "mock_reservation"),
        (
            "pms",
            "/available-rooms",
            {
                "grade": "standard",
                "checkInDate": "2026-12-18",
                "checkOutDate": "2026-12-16",
            },
            "mock_assignment",
        ),
        ("messaging", "/notices", {"reservationId": "A"}, "mock_guest_notice"),
    ],
)
def test_source_validation(env, service, path, bad, table):
    before = env.snapshot(table)
    response = env.request(service, "GET", P + path, params=bad, actor="worker")
    assert (
        response.status_code == 400 and response.json()["code"] == "invalid-parameter"
    )
    assert env.snapshot(table) == before


@pytest.mark.parametrize("cleaned,inspected,fault", [(0, 1, 0), (1, 0, 0), (1, 1, 1)])
def test_room_condition_independent_fields(env, cleaned, inspected, fault):
    seed(env)
    env.sql(
        "UPDATE mock_room_condition SET cleaned=%s,inspected=%s,out_of_service=%s,assignee_id=NULL WHERE property_id='p1' AND room_id='1203'",
        (cleaned, inspected, fault),
    )
    before = env.snapshot("mock_room_condition")
    response = env.request(
        "housekeeping", "GET", P + "/rooms/1203/condition", actor="worker"
    )
    assert response.status_code == 200
    data = response.json()
    assert (
        data["cleaned"],
        data["inspected"],
        data["outOfService"],
        data["assigneeId"],
    ) == (bool(cleaned), bool(inspected), bool(fault), None)
    assert env.snapshot("mock_room_condition") == before


def test_source_availability_interval(env):
    seed(env)
    env.sql("UPDATE mock_room SET grade='other' WHERE room_id='1205'")
    before = env.snapshot("mock_assignment", "mock_room")
    for start, end, expected in [
        ("2026-12-15", "2026-12-17", []),
        ("2026-12-18", "2026-12-19", ["1203"]),
    ]:
        response = env.request(
            "pms",
            "GET",
            P + "/available-rooms",
            actor="worker",
            params={"grade": "standard", "checkInDate": start, "checkOutDate": end},
        )
        assert response.status_code == 200
        assert [row["roomId"] for row in response.json()["items"]] == expected
    assert env.snapshot("mock_assignment", "mock_room") == before


def test_unknown_lookup_failure_never_dispatches_retry(env):
    import json

    seed(env)
    env.sql(
        """INSERT INTO arrival(property_id,reservation_id,reservation_version,assignment_version,room_id,
        required_room_grade,check_in_at,check_in_date,check_out_date,reservation_status,readiness,priority)
        SELECT property_id,reservation_id,reservation_version,assignment_version,'1203',required_grade,
        check_in_at,check_in_date,check_out_date,status,'not-ready','normal' FROM mock_reservation"""
    )
    payload = {
        "reservationId": "A",
        "assignmentVersion": 7,
        "roomId": "1203",
        "noticeKind": "room-change",
    }
    env.sql(
        """INSERT INTO operation(operation_key,property_id,reservation_id,kind,basis_version,target_ref,request_json,status,created_at,updated_at)
        VALUES ('lost','p1','A','guest-notice',7,'1203',%s,'unknown',UTC_TIMESTAMP(),UTC_TIMESTAMP())""",
        (json.dumps(payload),),
    )
    env.sql(
        """INSERT INTO operation_attempt(operation_key,attempt_no,status,scheduled_at,handed_off_at)
        VALUES ('lost',0,'unknown',UTC_TIMESTAMP(),UTC_TIMESTAMP())"""
    )
    before = env.snapshot(
        "mock_command_receipt", "mock_guest_notice", "event_outbox", "operation_attempt"
    )
    path = P + "/guest-notices/lost"
    env.control("messaging", "fail-next", method="GET", path=path, status=503)
    env.control("app", "run-recovery-once", operationKey="lost")
    calls = env.control("messaging", "received-requests", pathPrefix=path)
    assert any(
        c["method"] == "GET" and c["path"] == path and c["status"] == 503 for c in calls
    )
    assert not any(c["method"] == "PUT" for c in calls)
    assert env.sql("SELECT status FROM operation WHERE operation_key='lost'") == [
        {"status": "unknown"}
    ]
    assert (
        env.snapshot(
            "mock_command_receipt",
            "mock_guest_notice",
            "event_outbox",
            "operation_attempt",
        )
        == before
    )


@pytest.mark.parametrize("mode", ["empty", "partial", "overlap", "cancelled"])
def test_pms_reservation_modes(env, mode):
    seed(env)
    env.sql("DELETE FROM mock_assignment")
    if mode in ("partial", "overlap"):
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
                VALUES ('p1','A','1203','2026-12-16','2026-12-17','import')"""
        )
    if mode == "overlap":
        env.sql(
            """INSERT INTO mock_reservation SELECT property_id,'B',reservation_version,assignment_version,status,required_grade,check_in_at,check_in_date,check_out_date,observed_at FROM mock_reservation WHERE reservation_id='A'"""
        )
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
                VALUES ('p1','B','1203','2026-12-16','2026-12-17','import')"""
        )
    if mode == "cancelled":
        env.sql(
            "UPDATE mock_reservation SET status='cancelled' WHERE reservation_id='A'"
        )
    before = env.snapshot("mock_assignment", "mock_reservation")
    response = env.request("pms", "GET", P + "/reservations/A", actor="worker")
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == ("cancelled" if mode == "cancelled" else "confirmed")
    expected = (
        [{"roomId": "1203", "startsOn": "2026-12-16", "endsOn": "2026-12-17"}]
        if mode in ("partial", "overlap")
        else []
    )
    assert [
        {k: a[k] for k in ("roomId", "startsOn", "endsOn")} for a in body["assignments"]
    ] == expected
    assert bool(body["overlaps"]) == (mode == "overlap")
    assert env.snapshot("mock_assignment", "mock_reservation") == before


@pytest.mark.parametrize(
    "status,retryable",
    [("pending", None), ("failed", 0), ("failed", 1), ("succeeded", None)],
)
def test_notice_rows(env, status, retryable):
    seed(env)
    ok = status == "succeeded"
    env.sql(
        """INSERT INTO mock_guest_notice(property_id,operation_key,reservation_id,assignment_version,room_id,notice_kind,status,retryable,notice_id,dispatched_at,source_version)
        VALUES ('p1','notice-1','A',7,'1203','room-change',%s,%s,%s,%s,1)""",
        (
            status,
            retryable,
            "n1" if ok else None,
            "2026-12-16 06:30:00" if ok else None,
        ),
    )
    before = env.snapshot("mock_guest_notice")
    for version in (7, 8):
        resp = env.request(
            "messaging",
            "GET",
            P + "/notices",
            actor="worker",
            params={"reservationId": "A", "assignmentVersion": version},
        )
        assert resp.status_code == 200
        items = resp.json()["items"]
        if version == 8:
            assert items == []
        else:
            assert (
                len(items) == 1
                and items[0]["operationKey"] == "notice-1"
                and items[0]["status"] == status
            )
            if status == "failed":
                assert items[0]["retryable"] == bool(retryable)
            if ok:
                assert items[0]["noticeId"] == "n1" and items[0]["dispatchedAt"]
    assert env.snapshot("mock_guest_notice") == before


@pytest.mark.parametrize("actor", ["unauthorized", "invalid"])
@pytest.mark.parametrize("service,path,params,table", READS)
def test_source_unauthenticated(env, service, path, params, table, actor):
    before = env.snapshot(table)
    assert (
        env.request(service, "GET", P + path, actor=actor, params=params).status_code
        == 401
    )
    assert env.snapshot(table) == before


def test_batch_only_current_local_date(env):
    seed(env)
    seed_initial_notice(env)
    for key, date, status in [
        ("old", "2026-12-15", "confirmed"),
        ("next", "2026-12-17", "confirmed"),
        ("cancel", "2026-12-16", "cancelled"),
    ]:
        env.sql(
            """INSERT INTO mock_reservation(property_id,reservation_id,reservation_version,assignment_version,status,required_grade,check_in_at,check_in_date,check_out_date,observed_at)
                VALUES ('p1',%s,1,0,%s,'standard',%s,%s,'2026-12-19',UTC_TIMESTAMP())""",
            (key, status, date + " 07:00:00", date),
        )
    url = P + "/readiness-checks/b1"
    assert (
        env.request(
            "app", "PUT", url, actor="worker", json={"localDate": "2026-12-16"}
        ).status_code
        == 201
    )
    env.until(
        lambda: env.request("app", "GET", url, actor="worker").json()["status"]
        == "succeeded"
    )
    assert_one_batch_generation(env)


def test_empty_batch(env):
    url = P + "/readiness-checks/b-empty"
    assert (
        env.request(
            "app", "PUT", url, actor="worker", json={"localDate": "2026-12-16"}
        ).status_code
        == 201
    )
    env.until(
        lambda: env.request("app", "GET", url, actor="worker").json()["status"]
        == "succeeded"
    )
    assert env.sql("SELECT * FROM readiness_check") == []


def test_batch_execution_failure(env):
    url = P + "/readiness-checks/b-failed"
    env.control("app", "fail-batch-execution", checkId="b-failed")
    assert (
        env.request(
            "app", "PUT", url, actor="worker", json={"localDate": "2026-12-16"}
        ).status_code
        == 201
    )

    def failed():
        response = env.request("app", "GET", url, actor="worker")
        assert response.status_code == 200
        result = response.json()
        return result["status"] == "failed" and result["reasonCode"]

    env.until(failed)
    assert env.sql(
        "SELECT status FROM scheduled_property_check WHERE check_id='b-failed'"
    ) == [{"status": "failed"}]


def test_grant_version_scope_and_retired_grant(env):
    seed(env)
    env.sql(
        "UPDATE mock_access_grant SET revoke_key='revoke',revoked_at=UTC_TIMESTAMP() WHERE grant_id='g-old'"
    )
    env.sql(
        """INSERT INTO mock_access_grant(property_id,grant_id,reservation_id,assignment_version,room_id,prepare_key,prepared_at,source_version)
        VALUES ('p1','g-new','A',8,'1205','new',UTC_TIMESTAMP(),1)"""
    )
    before = env.snapshot("mock_access_grant")
    for version, expected in [
        (7, ["g-old"]),
        (8, ["g-new"]),
        (9, []),
        (None, ["g-new", "g-old"]),
    ]:
        params = {"reservationId": "A"}
        if version is not None:
            params["assignmentVersion"] = version
        response = env.request(
            "access", "GET", P + "/grants", actor="worker", params=params
        )
        assert response.status_code == 200
        rows = response.json()["items"]
        assert sorted(r["grantId"] for r in rows) == expected
        if version is None:
            assert len({r["status"] for r in rows}) == 2
    assert env.snapshot("mock_access_grant") == before


@pytest.mark.parametrize(
    "day,expected", [("2026-12-15", []), ("2026-12-16", ["A"]), ("2026-12-17", [])]
)
def test_pms_arrival_date_filter(env, day, expected):
    seed(env)
    before = env.snapshot("mock_reservation")
    response = env.request(
        "pms", "GET", P + "/reservations", actor="worker", params={"arrivalDate": day}
    )
    assert response.status_code == 200
    assert [x["id"] for x in response.json()["items"]] == expected
    assert env.snapshot("mock_reservation") == before


@pytest.mark.parametrize("service,path,params,table", [READS[i] for i in (0, 2, 4, 5)])
@pytest.mark.parametrize("limit,expire", [(1, False), (100, False), (1, True)])
def test_source_list_complete(env, service, path, params, table, limit, expire):
    seed(env)
    if path == "/reservations":
        env.sql(
            """INSERT INTO mock_reservation SELECT property_id,'B',reservation_version,assignment_version,status,required_grade,check_in_at,check_in_date,check_out_date,observed_at FROM mock_reservation WHERE reservation_id='A'"""
        )
        field, expected = "id", ["A", "B"]
    elif path == "/available-rooms":
        env.sql("INSERT INTO mock_room VALUES ('p1','1204','1204','standard')")
        field, expected = "roomId", ["1204", "1205"]
    elif path == "/grants":
        env.sql(
            """INSERT INTO mock_access_grant(property_id,grant_id,reservation_id,assignment_version,room_id,prepare_key,prepared_at,source_version)
            VALUES ('p1','g-2','A',8,'1205','new',UTC_TIMESTAMP(),1)"""
        )
        field, expected = "grantId", ["g-2", "g-old"]
    else:
        for i, kind in enumerate(("initial", "room-change")):
            env.sql(
                """INSERT INTO mock_guest_notice(property_id,operation_key,reservation_id,assignment_version,room_id,notice_kind,status,notice_id,dispatched_at,source_version)
                VALUES ('p1',%s,'A',7,'1203',%s,'succeeded',%s,UTC_TIMESTAMP(),1)""",
                (f"key{i}", kind, f"n{i}"),
            )
        field, expected = "noticeId", ["n0", "n1"]
    before = env.snapshot(table)
    response = env.request(
        service, "GET", P + path, actor="worker", params={**params, "limit": limit}
    )
    assert response.status_code == 200
    first = response.json()
    if expire:
        old = first
        assert len(old["items"]) == 1 and old["nextCursor"]
        env.control(service, "expire-snapshot", snapshotId=old["snapshotId"])
        expired = env.request(
            service,
            "GET",
            P + path,
            actor="worker",
            params={**params, "limit": limit, "cursor": old["nextCursor"]},
        )
        assert (
            expired.status_code == 409 and expired.json()["code"] == "snapshot-expired"
        )
        restarted = env.request(
            service, "GET", P + path, actor="worker", params={**params, "limit": limit}
        )
        assert restarted.status_code == 200
        first = restarted.json()
        assert first["snapshotId"] and first["snapshotId"] != old["snapshotId"]
    items = first["items"]
    if limit == 1:
        assert len(items) == 1 and first["nextCursor"]
        response = env.request(
            service,
            "GET",
            P + path,
            actor="worker",
            params={**params, "limit": 1, "cursor": first["nextCursor"]},
        )
        assert response.status_code == 200
        last = response.json()
        assert last["snapshotId"] == first["snapshotId"] and last["nextCursor"] is None
        items += last["items"]
    else:
        assert first["nextCursor"] is None
    assert sorted(x[field] for x in items) == expected
    assert env.snapshot(table) == before


@pytest.mark.parametrize("service,path,body,table", COMMANDS)
def test_service_command_wrong_actor(env, service, path, body, table):
    before = env.snapshot(table, "mock_command_receipt", "event_outbox")
    assert (
        env.request(service, "PUT", P + path, actor="operator", json=body).status_code
        == 403
    )
    assert env.snapshot(table, "mock_command_receipt", "event_outbox") == before


@pytest.mark.parametrize("expected_version", [11, 12])
def test_assignment_conflict(env, expected_version):
    seed(env)
    _, path, body, table = COMMANDS[1]
    if expected_version == 12:
        env.sql(
            """INSERT INTO mock_reservation SELECT property_id,'B',reservation_version,assignment_version,status,required_grade,check_in_at,check_in_date,check_out_date,observed_at FROM mock_reservation WHERE reservation_id='A'"""
        )
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin) VALUES ('p1','B','1205','2026-12-17','2026-12-18','import')"""
        )
    before = env.snapshot(table, "mock_reservation", "event_outbox")
    response = env.request(
        "pms",
        "PUT",
        P + path,
        actor="worker",
        json={**body, "expectedReservationVersion": expected_version},
    )
    assert response.status_code == 409
    assert env.snapshot(table, "mock_reservation", "event_outbox") == before
