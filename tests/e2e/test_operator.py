"""운영자 REST 계약 U01~U11. HTTP 호출 전후의 DB를 별도 연결에서 확인한다."""

import concurrent.futures
import json
from datetime import datetime, timezone

import pytest

API = "/api/v1"
P = "/properties/p1"
R = P + "/arrivals/A"
C = P + "/room-changes/c1"
Q = C + "/proposals/q1/approval"


def call(env, method, path, **kwargs):
    return env.request("app", method, API + path, **kwargs)


def arrival(env, reservation="A", site="p1", ready="ready", priority="normal"):
    env.sql(
        """INSERT INTO arrival
        (property_id,reservation_id,reservation_version,assignment_version,room_id,
         required_room_grade,check_in_at,check_in_date,check_out_date,
         reservation_status,readiness,priority)
        VALUES (%s,%s,12,7,'1203','standard','2026-12-16 07:00:00',
        '2026-12-16','2026-12-18','confirmed',%s,%s)""",
        (site, reservation, ready, priority),
    )


@pytest.mark.parametrize(
    "actor,expected", [("operator", ["p1"]), ("empty", []), ("both", ["p1", "p2"])]
)
def test_u01_properties(env, actor, expected):
    before = env.snapshot("property")
    res = call(env, "GET", "/properties", actor=actor)
    assert res.status_code == 200
    rows = {r["property_id"]: r for r in before["property"]}
    assert sorted(res.json()["items"], key=lambda x: x["id"]) == [
        {"id": k, "name": rows[k]["name"], "timeZone": rows[k]["time_zone"]}
        for k in expected
    ]
    assert res.json()["nextCursor"] is None
    assert env.snapshot("property") == before


@pytest.mark.parametrize(
    "path",
    [
        "/properties",
        P + "/readiness-summary",
        P + "/arrivals",
        R,
        P + "/reservations/A/history",
        C,
        Q,
        "/evaluation-runs/run1",
    ],
)
@pytest.mark.parametrize("actor", ["invalid", "unauthorized"])
def test_read_auth(env, path, actor):
    before = env.snapshot("arrival", "operation", "event_outbox")
    res = call(env, "GET", path, actor=actor)
    assert res.status_code == 401
    assert res.json()["code"] == "authentication-required"
    assert env.snapshot("arrival", "operation", "event_outbox") == before


def test_u02_u03_summary_filtered_arrivals(env):
    path = P + "/readiness-summary"
    counts = ("total", "ready", "notReady", "urgent")
    empty = call(env, "GET", path)
    assert empty.status_code == 200
    assert [empty.json()[key] for key in counts] == [0, 0, 0, 0]
    arrival(env)
    arrival(env, "B", ready="not-ready", priority="urgent")
    arrival(env, "C", ready="ready", priority="urgent")
    arrival(env, "D", ready="not-ready")
    arrival(env, "E")
    arrival(env, "F")
    arrival(env, "B", "p2")
    env.sql(
        "UPDATE arrival SET reservation_status='cancelled',readiness='excluded' WHERE reservation_id='E'"
    )
    env.sql(
        "UPDATE arrival SET check_in_date='2026-12-17',check_in_at='2026-12-17 07:00:00' WHERE reservation_id='F'"
    )
    before = env.snapshot("arrival", "operation")
    summary = call(env, "GET", path)
    assert summary.status_code == 200
    body = summary.json()
    assert [body[key] for key in counts] == [4, 2, 2, 2]
    assert body["localDate"] == "2026-12-16"
    assert datetime.fromisoformat(body["asOf"].replace("Z", "+00:00")) == datetime(
        2026, 12, 16, 6, 30, tzinfo=timezone.utc
    )
    for params, ids in [
        ({}, ["A", "B", "C", "D"]),
        ({"priority": "urgent"}, ["B", "C"]),
        ({"readiness": "not-ready"}, ["B", "D"]),
        ({"priority": "urgent", "readiness": "not-ready"}, ["B"]),
        ({"priority": "watch", "readiness": "ready"}, []),
    ]:
        res = call(env, "GET", P + "/arrivals", params=params)
        assert res.status_code == 200
        assert [row["reservationId"] for row in res.json()["items"]] == ids
    assert env.snapshot("arrival", "operation") == before


@pytest.mark.parametrize(
    "path",
    [
        R,
        P + "/reservations/A/history",
        C,
        Q,
        P + "/reservations/A/readiness-checks/missing",
        "/evaluation-runs/missing",
    ],
)
def test_missing_resource(env, path):
    before = env.snapshot(
        "arrival", "readiness_check", "operation", "reservation_history"
    )
    res = call(
        env, "GET", path, actor="evaluator" if "evaluation" in path else "operator"
    )
    assert res.status_code == 404
    assert (
        env.snapshot("arrival", "readiness_check", "operation", "reservation_history")
        == before
    )


def test_u07_x03_request_key_scopes(env):
    locations = set()
    for site, reservation in [("p1", "A"), ("p1", "B"), ("p2", "A")]:
        arrival(env, reservation, site)
        path = f"/properties/{site}/arrivals/{reservation}/readiness-checks"
        args = {"actor": "both", "headers": {"Idempotency-Key": "k1"}}
        created = call(env, "POST", path, **args)
        assert created.status_code == 201
        locations.add(created.headers["Location"])
        replay = call(env, "POST", path, **args)
        assert replay.status_code == 200
        assert replay.headers["Location"] == created.headers["Location"]
    assert len(locations) == 3
    assert (
        len(env.sql("SELECT check_id FROM readiness_check WHERE request_key='k1'")) == 3
    )
    a = env.sql(
        "SELECT check_id FROM readiness_check WHERE property_id='p1' AND reservation_id='A'"
    )[0]
    assert (
        call(
            env, "GET", P + "/reservations/B/readiness-checks/" + a["check_id"]
        ).status_code
        == 404
    )


@pytest.mark.parametrize("limit", [0, 101])
def test_u03_invalid_limit(env, limit):
    res = call(env, "GET", P + "/arrivals", params={"limit": limit})
    assert res.status_code == 400
    assert res.json()["code"] == "invalid-parameter"


def test_u05_history(env):
    arrival(env)
    path = P + "/reservations/A/history"
    empty = call(env, "GET", path)
    assert empty.status_code == 200 and empty.json()["items"] == []
    rows = [
        ("approved", "succeeded", None, 0),
        ("dispatched", "failed", "unavailable", 2),
        ("held", "blocked", "awaiting-confirmation", 2),
        ("cancelled", "cancelled", "reservation-cancelled", 3),
    ]
    for kind, result, reason, minute in rows:
        env.sql(
            """INSERT INTO reservation_history
            (property_id,reservation_id,occurred_at,kind,result,reason)
            VALUES ('p1','A',%s,%s,%s,%s)""",
            (f"2026-12-16 06:{minute:02}:00", kind, result, reason),
        )
    env.sql(
        "UPDATE arrival SET reservation_status='cancelled',readiness='excluded' WHERE reservation_id='A'"
    )
    before = env.snapshot("arrival", "reservation_history")
    params = {"limit": 1}
    cursors = set()
    seen = []
    expected = {kind: (result, reason, minute) for kind, result, reason, minute in rows}
    for index in range(len(rows)):
        response = call(env, "GET", path, params=params)
        assert response.status_code == 200
        page = response.json()
        (item,) = page["items"]
        kind = item["kind"]
        result, reason, minute = expected[kind]
        instant = datetime.fromisoformat(item["occurredAt"].replace("Z", "+00:00"))
        assert instant == datetime(2026, 12, 16, 6, minute, tzinfo=timezone.utc)
        assert (item["result"], item["reason"]) == (result, reason)
        assert item["operationKey"] is None and item["roomChangeId"] is None
        seen.append(kind)
        cursor = page["nextCursor"]
        if index < len(rows) - 1:
            assert isinstance(cursor, str) and cursor and cursor not in cursors
            cursors.add(cursor)
            params["cursor"] = cursor
        else:
            assert cursor is None
    assert seen[0] == "cancelled" and seen[-1] == "approved"
    assert set(seen[1:3]) == {"dispatched", "held"}
    assert env.snapshot("arrival", "reservation_history") == before


def check(env, status="completed", verdict="ready", *, housekeeping_age=60):
    env.sql(
        """INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,
        trigger_kind,requested_at,finished_at,status,verdict)
        VALUES ('ch1','p1','A',1,'scheduled',UTC_TIMESTAMP() - INTERVAL 120 SECOND,
        UTC_TIMESTAMP() - INTERVAL 59 SECOND,%s,%s)""",
        (status, verdict),
    )
    for kind in ("reservation", "assignment", "housekeeping", "access", "notice"):
        age = housekeeping_age if kind == "housekeeping" else 60
        env.sql(
            """INSERT INTO condition_observation(check_id,condition_kind,status,observed_at,
            last_confirmed_at) VALUES ('ch1',%s,'met',UTC_TIMESTAMP() - INTERVAL %s SECOND,
            UTC_TIMESTAMP() - INTERVAL %s SECOND)""",
            (kind, age, age),
        )
    env.sql("""UPDATE arrival SET check_generation=1,
        last_checked_at=UTC_TIMESTAMP() - INTERVAL 59 SECOND
        WHERE property_id='p1' AND reservation_id='A'""")


def assert_check_read(env, path, *, housekeeping_age=60, expired=False):
    arrival(env)
    check(env, housekeeping_age=housekeeping_age)
    tables = (
        "arrival",
        "readiness_check",
        "condition_observation",
        "operation",
        "reservation_history",
    )
    before = env.snapshot(*tables)
    response = call(env, "GET", path)
    assert env.snapshot(*tables) == before
    assert response.status_code == 200
    body = response.json()
    assert body["readiness"] == ("not-ready" if expired else "ready")
    conditions = body["conditions"]
    expected = {row["condition_kind"]: row for row in before["condition_observation"]}
    assert len(expected) == 5
    assert conditions.keys() == expected.keys()
    for kind, condition in conditions.items():
        observed = expected[kind]
        if expired and kind == "housekeeping":
            assert condition["status"] == "unknown"
            assert condition["reasonCode"] == "expired"
        else:
            assert condition["status"] == observed["status"] == "met"
            assert condition["reasonCode"] == observed["reason_code"]
        assert datetime.fromisoformat(
            condition["lastConfirmedAt"].replace("Z", "+00:00")
        ) == observed["last_confirmed_at"].replace(tzinfo=timezone.utc)


@pytest.mark.parametrize("age", [60, 119, 120])
def test_observation_clock_fixture(env, age):
    arrival(env)
    check(env, housekeeping_age=age)
    rows = env.sql(
        "SELECT condition_kind, observed_at, last_confirmed_at FROM condition_observation"
    )
    assert len(rows) == 5
    for row in rows:
        seconds = age if row["condition_kind"] == "housekeeping" else 60
        assert row["observed_at"] == row["last_confirmed_at"]
        assert (
            datetime.fromisoformat(env.variables["E2E_CLOCK"])
            - row["observed_at"].replace(tzinfo=timezone.utc)
        ).total_seconds() == seconds


def test_u04_check_result(env):
    assert_check_read(env, R)


def test_u08_check_result(env):
    assert_check_read(env, P + "/reservations/A/readiness-checks/ch1")


@pytest.mark.parametrize("age,expired", [(119, False), (120, True)])
def test_u04_observation_expiry(env, age, expired):
    assert_check_read(env, R, housekeeping_age=age, expired=expired)


def proposal(env, change="c1", proposal="q1", room="1205", create_case=True):
    if create_case:
        env.sql(
            """INSERT INTO readiness_problem(problem_id,property_id,reservation_id,target_key,
            reason_code,opened_at) VALUES (%s,'p1','A',%s,'fault',NOW())""",
            (change, change),
        )
        env.sql(
            """INSERT INTO change_case(change_id,property_id,reservation_id,problem_id,
            stage,created_at,updated_at) VALUES (%s,'p1','A',%s,'review',NOW(),NOW())""",
            (change, change),
        )
    env.sql(
        """INSERT INTO room_proposal(proposal_id,change_id,room_id,room_label,
        expected_reservation_version,check_in_date,check_out_date,proposed_at,status)
        VALUES (%s,%s,%s,%s,12,'2026-12-16','2026-12-18',NOW(),'pending')""",
        (proposal, change, room, room),
    )


def test_u06_x02_proposal_ownership(env):
    arrival(env)
    proposal(env)
    proposal(env, "c2", "q2", "1206")
    before = env.snapshot(
        "change_case", "room_proposal", "proposal_approval", "operation"
    )
    res = call(env, "GET", C)
    assert res.status_code == 200
    assert res.json()["stage"] == "review"
    assert [x["id"] for x in res.json()["proposals"]] == ["q1"]
    wrong = Q.replace("q1", "q2")
    assert (
        call(env, "PUT", wrong, json={"expectedReservationVersion": 12}).status_code
        == 404
    )
    assert call(env, "GET", wrong).status_code == 404
    assert (
        env.snapshot("change_case", "room_proposal", "proposal_approval", "operation")
        == before
    )


def approval_fixture(env):
    arrival(env)
    proposal(env)
    proposal(env, "c1", "q2", "1206", False)
    env.sql(
        """INSERT INTO mock_reservation VALUES ('p1','A',12,7,'confirmed','standard',
        '2026-12-16 07:00:00','2026-12-16','2026-12-18',NOW())"""
    )
    for room in ("1203", "1205", "1206"):
        env.sql("INSERT INTO mock_room VALUES ('p1',%s,%s,'standard')", (room, room))
        env.sql(
            "INSERT INTO mock_room_condition VALUES ('p1',%s,1,1,%s,'worker',1,NOW())",
            (room, int(room == "1203")),
        )
    env.sql(
        """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
        VALUES ('p1','A','1203','2026-12-16','2026-12-18','import')"""
    )


def assert_invalidated(env):
    (row,) = env.sql(
        "SELECT status,invalidation_reason FROM room_proposal WHERE proposal_id='q1'"
    )
    assert row["status"] == "invalidated" and row["invalidation_reason"]


def test_u09_x01_competing_candidates(env):
    approval_fixture(env)

    def approve(q):
        return call(
            env, "PUT", Q.replace("q1", q), json={"expectedReservationVersion": 12}
        )

    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(approve, ("q1", "q2")))
    assert sorted(r.status_code for r in results) == [201, 409]
    success = next(r for r in results if r.status_code == 201)
    assert (
        next(r for r in results if r.status_code == 409).json()["code"]
        == "approval-conflict"
    )
    winner = ("q1", "q2")[results.index(success)]
    room = {"q1": "1205", "q2": "1206"}[winner]
    response = success.json()
    assert (
        response["changeId"],
        response["proposalId"],
        response["roomId"],
        response["expectedReservationVersion"],
    ) == ("c1", winner, room, 12)
    assert env.sql("SELECT proposal_id,approved_by FROM proposal_approval") == [
        {"proposal_id": winner, "approved_by": "operator"}
    ]
    (operation,) = env.sql(
        "SELECT property_id,reservation_id,change_id,target_ref,request_json FROM operation WHERE kind='assignment-change'"
    )
    assert [
        operation[key]
        for key in ("property_id", "reservation_id", "change_id", "target_ref")
    ] == ["p1", "A", "c1", winner]
    command = operation["request_json"]
    if isinstance(command, str):
        command = json.loads(command)
    assert (
        command["proposalId"],
        command["roomId"],
        command["expectedReservationVersion"],
    ) == (winner, room, 12)
    replay = approve(winner)
    assert (
        replay.status_code == 200
        and replay.headers["Location"] == success.headers["Location"]
    )
    from urllib.parse import urlsplit

    location = urlsplit(success.headers["Location"]).path
    change_href = urlsplit(success.json()["changeHref"]).path
    assert env.request("app", "GET", location).json()["proposalId"] == winner
    assert env.request("app", "GET", change_href).json()["reservationId"] == "A"
    assert (
        env.sql("SELECT status FROM room_proposal WHERE proposal_id=%s", (winner,))[0][
            "status"
        ]
        == "approved"
    )
    approved = call(env, "GET", Q.replace("q1", winner))
    assert approved.status_code == 200 and approved.json()["proposalId"] == winner


def test_u11_evaluation(env):
    env.sql("INSERT INTO evaluation_run VALUES ('run1',NOW(),3)")
    env.sql("INSERT INTO evaluation_property VALUES ('run1','p1')")
    env.sql(
        "INSERT INTO evaluation_comparison VALUES ('run1','cmp',0.05,120,'exception-review')"
    )
    for name, cancelled in [("A", 0), ("B", 0), ("C", 0), ("D", 1)]:
        env.sql(
            "INSERT INTO evaluation_sample VALUES ('run1','p1',%s,'2026-12-16 07:00:00',%s)",
            (name, cancelled),
        )
    for problem in ("auto", "missed"):
        env.sql(
            "INSERT INTO evaluation_problem VALUES ('run1','p1','A',%s,'detected')",
            (problem,),
        )
    env.sql(
        """INSERT INTO evaluation_case VALUES ('run1','cmp','case1','p1','A','missed',NULL,
        'miss',NOW(),'detected','missed')"""
    )
    env.sql(
        """INSERT INTO evaluation_case VALUES ('run1','cmp','case2','p1','B',NULL,NULL,
        'false-alarm',NOW(),'normal','alert')"""
    )
    expected = dict(
        zip(
            (
                "on-time-readiness",
                "review-time-reduction",
                "automatic-resolution",
                "miss-rate",
                "false-alarm-rate",
            ),
            ((2, 3), (40, 100), (1, 2), (1, 2), (1, 2)),
        )
    )
    for name, (num, den) in expected.items():
        env.sql(
            """INSERT INTO evaluation_metric(run_id,comparison_id,metric,numerator,denominator)
                VALUES ('run1','cmp',%s,%s,%s)""",
            (name, num, den),
        )
    before = env.snapshot("evaluation_run", "evaluation_metric", "evaluation_case")
    response = call(env, "GET", "/evaluation-runs/run1", actor="evaluator")
    assert response.status_code == 200
    data = response.json()
    assert data["sampleSize"] == 3 and data["runId"] == "run1"
    assert {(c["reservationId"], c["problemId"]) for c in data["cases"]} == {
        ("A", "missed"),
        ("B", None),
    }
    metrics = data["comparisons"][0]["metrics"]
    if isinstance(metrics, list):
        metrics = {m["metric"]: m for m in metrics}
    assert set(metrics) == set(expected)
    for name, (num, den) in expected.items():
        assert metrics[name]["numerator"] == num and metrics[name]["denominator"] == den
        assert metrics[name]["value"] == pytest.approx(num / den)
    assert (
        env.snapshot("evaluation_run", "evaluation_metric", "evaluation_case") == before
    )


@pytest.mark.parametrize(
    "path,method,body",
    [
        ("/properties/p2/readiness-summary", "GET", None),
        ("/properties/p2/arrivals", "GET", None),
        ("/properties/p2/arrivals/A", "GET", None),
        ("/properties/p2/reservations/A/history", "GET", None),
        ("/properties/p2/room-changes/c1", "GET", None),
        ("/properties/p2/arrivals/A/readiness-checks", "POST", None),
        (
            "/properties/p2/room-changes/c1/proposals/q1/approval",
            "PUT",
            {"expectedReservationVersion": 12},
        ),
    ],
)
def test_property_forbidden(env, path, method, body):
    before = env.snapshot(
        "arrival", "room_proposal", "proposal_approval", "operation", "readiness_check"
    )
    response = call(env, method, path, json=body, headers={"Idempotency-Key": "denied"})
    assert response.status_code == 403
    assert response.json()["code"] == "access-denied"
    assert (
        env.snapshot(
            "arrival",
            "room_proposal",
            "proposal_approval",
            "operation",
            "readiness_check",
        )
        == before
    )


@pytest.mark.parametrize(
    "params", [{"priority": "invalid"}, {"readiness": "invalid"}, {"cursor": "broken"}]
)
def test_u03_filter_rejection(env, params):
    before = env.snapshot("arrival", "operation")
    assert call(env, "GET", P + "/arrivals", params=params).status_code == 400
    assert env.snapshot("arrival", "operation") == before


def test_u03_page_boundaries(env):
    for name in ("C", "A", "B"):
        arrival(env, name)
    params = {"limit": 1}
    before = env.snapshot("arrival")
    cursors = set()
    for expected in ("A", "B", "C"):
        res = call(env, "GET", P + "/arrivals", params=params)
        assert res.status_code == 200
        data = res.json()
        assert [x["reservationId"] for x in data["items"]] == [expected]
        cursor = data["nextCursor"]
        if expected == "C":
            assert cursor is None
        else:
            assert isinstance(cursor, str) and cursor and cursor not in cursors
            cursors.add(cursor)
            params["cursor"] = cursor
    assert env.snapshot("arrival") == before


def test_u07_replay_after_cancellation(env):
    arrival(env)
    path = R + "/readiness-checks"
    first = call(env, "POST", path, headers={"Idempotency-Key": "accepted"})
    assert first.status_code == 201
    env.sql(
        "UPDATE arrival SET reservation_status='cancelled',readiness='excluded' WHERE property_id='p1' AND reservation_id='A'"
    )
    replay = call(env, "POST", path, headers={"Idempotency-Key": "accepted"})
    assert replay.status_code == 200
    assert replay.headers["Location"] == first.headers["Location"]
    assert (
        call(env, "POST", path, headers={"Idempotency-Key": "new"}).status_code == 404
    )
    assert (
        len(env.sql("SELECT check_id FROM readiness_check WHERE reservation_id='A'"))
        == 1
    )


def test_u08_superseded(env):
    arrival(env)
    check(env)
    env.sql(
        """INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,
        trigger_kind,requested_at,status) VALUES ('ch2','p1','A',2,'scheduled',NOW(),'pending')"""
    )
    env.sql(
        "UPDATE readiness_check SET verdict=NULL,status='superseded',superseded_by='ch2' WHERE check_id='ch1'"
    )
    prefix = P + "/reservations/A/readiness-checks/"
    before = env.snapshot("arrival", "readiness_check", "operation")
    old = call(env, "GET", prefix + "ch1").json()
    assert old["status"] == "superseded" and "readiness" not in old
    new = call(env, "GET", prefix + old["supersededByCheckId"])
    assert new.status_code == 200 and new.json()["status"] == "pending"
    assert env.snapshot("arrival", "readiness_check", "operation") == before


@pytest.mark.parametrize(
    "status,reason",
    [
        ("review", None),
        ("awaiting-confirmations", None),
        ("preparing-access", None),
        ("dispatching-notice", None),
        ("rechecking", None),
        ("completed", None),
        ("blocked", "candidate-source-unknown"),
        ("blocked", "no-eligible-room"),
        ("blocked", "assignment-superseded"),
        ("cancelled", None),
    ],
)
def test_u06_stages(env, status, reason):
    arrival(env)
    proposal(env)
    env.sql(
        "UPDATE change_case SET stage=%s,blocked_reason=%s WHERE change_id='c1'",
        (status, reason),
    )
    before = env.snapshot("change_case", "operation")
    res = call(env, "GET", C)
    assert (
        res.status_code == 200
        and res.json()["stage"] == status
        and res.json()["blockedReason"] == reason
    )
    assert env.snapshot("change_case", "operation") == before


def test_x04_local_midnight(env):
    import time

    for reservation, day in (("A", "16"), ("B", "17")):
        arrival(env, reservation)
        date = "2026-12-" + day
        env.sql(
            "UPDATE arrival SET check_in_date=%s,check_in_at=%s WHERE reservation_id=%s",
            (date, date + " 07:00:00", reservation),
        )
        env.sql(
            """INSERT INTO mock_reservation VALUES ('p1',%s,12,7,'confirmed','standard',
            %s,%s,'2026-12-18',NOW())""",
            (reservation, date + " 07:00:00", date),
        )
    for instant, reservation in (
        ("2026-12-16T23:59:59+09:00", "A"),
        ("2026-12-17T00:00:00+09:00", "B"),
    ):
        env.control("app", "set-clock", at=instant)
        before = env.snapshot("arrival", "readiness_check")
        summary = call(env, "GET", P + "/readiness-summary")
        listed = call(env, "GET", P + "/arrivals")
        assert summary.status_code == listed.status_code == 200
        assert (
            summary.json()["localDate"] == instant[:10] and summary.json()["total"] == 1
        )
        assert [r["reservationId"] for r in listed.json()["items"]] == [reservation]
        assert env.snapshot("arrival", "readiness_check") == before
        batch = P + "/readiness-checks/batch-" + reservation
        assert (
            call(
                env, "PUT", batch, json={"localDate": instant[:10]}, actor="worker"
            ).status_code
            == 201
        )
        for _ in range(100):
            rows = env.sql(
                "SELECT status FROM scheduled_property_check WHERE check_id=%s",
                ("batch-" + reservation,),
            )
            if rows and rows[0]["status"] == "succeeded":
                break
            time.sleep(0.1)
        else:
            pytest.fail("지점 배치가 시간 내 완료되지 않음")
        olds = {r["check_id"] for r in before["readiness_check"]}
        checks = env.sql("SELECT check_id,reservation_id FROM readiness_check")
        assert [r["reservation_id"] for r in checks if r["check_id"] not in olds] == [
            reservation
        ]


@pytest.mark.parametrize("second", [False, True])
def test_u09_503_recovery(env, second):
    approval_fixture(env)

    def fail_validation():
        env.control(
            "housekeeping",
            "fail-next",
            method="GET",
            path=API + P + "/rooms/1205/condition",
            status=503,
        )

    def approve():
        return call(env, "PUT", Q, json={"expectedReservationVersion": 12})

    fail_validation()
    assert approve().status_code == 503
    assert env.sql("SELECT proposal_id FROM proposal_approval") == []
    assert (
        env.sql("SELECT operation_key FROM operation WHERE kind='assignment-change'")
        == []
    )
    assert env.sql("SELECT status FROM room_proposal WHERE proposal_id='q1'") == [
        {"status": "pending"}
    ]
    if second:
        env.sql(
            "UPDATE mock_room_condition SET cleaned=0,source_version=2 WHERE room_id='1205'"
        )
        rejected = approve()
        assert (
            rejected.status_code == 409
            and rejected.json()["code"] == "proposal-unavailable"
        )
        assert_invalidated(env)
        assert env.sql("SELECT proposal_id FROM proposal_approval") == []
        assert (
            env.sql(
                "SELECT operation_key FROM operation WHERE kind='assignment-change'"
            )
            == []
        )
    else:
        first = approve()
        assert first.status_code == 201
        fail_validation()
        replay = approve()
        assert (
            replay.status_code == 200
            and replay.headers["Location"] == first.headers["Location"]
        )
        assert env.sql("SELECT proposal_id FROM proposal_approval") == [
            {"proposal_id": "q1"}
        ]


def test_u09_same_proposal_concurrent(env):
    approval_fixture(env)
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        results = list(
            pool.map(
                lambda _: call(env, "PUT", Q, json={"expectedReservationVersion": 12}),
                range(2),
            )
        )
    assert sorted(r.status_code for r in results) == [200, 201]
    assert len({r.headers["Location"] for r in results}) == 1
    assert env.sql("SELECT proposal_id FROM proposal_approval") == [
        {"proposal_id": "q1"}
    ]
    assert (
        len(
            env.sql(
                "SELECT operation_key FROM operation WHERE kind='assignment-change'"
            )
        )
        == 1
    )


@pytest.mark.parametrize(
    "status,verdict,reason",
    [
        ("pending", None, None),
        ("failed", None, "source-unavailable"),
        ("completed", "not-ready", None),
        ("completed", "excluded", None),
    ],
)
def test_u08_states(env, status, verdict, reason):
    arrival(env)
    if verdict == "excluded":
        env.sql(
            "UPDATE arrival SET reservation_status='cancelled',readiness='excluded'"
        )
    env.sql(
        """INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,trigger_kind,request_key,
        requested_at,finished_at,status,verdict,error_code)
        VALUES ('ch','p1','A',1,'manual','k1',NOW(),IF(%s='pending',NULL,NOW()),%s,%s,%s)""",
        (status, status, verdict, reason),
    )
    before = env.snapshot("readiness_check", "arrival", "operation")
    resp = call(env, "GET", P + "/reservations/A/readiness-checks/ch")
    assert resp.status_code == 200 and resp.json()["status"] == status
    if reason:
        assert resp.json()["reasonCode"] == reason
    if verdict:
        assert resp.json()["readiness"] == verdict
    assert env.snapshot("readiness_check", "arrival", "operation") == before


def test_u11_zero_and_permissions(env):
    env.sql("INSERT INTO evaluation_run VALUES ('run1',NOW(),0)")
    for site in ("p1", "p2"):
        env.sql("INSERT INTO evaluation_property VALUES ('run1',%s)", (site,))
    env.sql(
        "INSERT INTO evaluation_comparison VALUES ('run1','cmp',0,0,'exception-review')"
    )
    env.sql(
        """INSERT INTO evaluation_metric(run_id,comparison_id,metric,numerator,denominator)
        VALUES ('run1','cmp','miss-rate',0,0)"""
    )
    before = env.snapshot("evaluation_metric")
    path = "/evaluation-runs/run1"
    mixed = call(env, "GET", path, actor="limited-evaluator")
    denied = call(env, "GET", path, actor="operator")
    allowed = call(env, "GET", path, actor="evaluator")
    assert (mixed.status_code, denied.status_code, allowed.status_code) == (
        404,
        403,
        200,
    )
    metrics = allowed.json()["comparisons"][0]["metrics"]
    if isinstance(metrics, list):
        metrics = {r["metric"]: r for r in metrics}
    assert metrics["miss-rate"]["value"] is None
    assert env.snapshot("evaluation_metric") == before


@pytest.mark.parametrize(
    "age,reason,action",
    [
        (119, None, None),
        (120, "expired", "정비 상태 재조회"),
        (119, "source-unavailable", "정비 상태 재조회"),
        (119, "unassigned", "대체 객실 검토"),
    ],
)
def test_u03_u04_current_assessment(env, age, reason, action):
    arrival(env)
    check(env, housekeeping_age=age)
    if reason == "unassigned":
        env.sql("UPDATE arrival SET room_id=NULL")
    elif reason == "source-unavailable":
        env.sql(
            "UPDATE condition_observation SET status='unknown', reason_code='source-unavailable' "
            "WHERE condition_kind='housekeeping'"
        )
    tables = ("arrival", "condition_observation", "readiness_check", "operation")
    before = env.snapshot(*tables)
    listing = call(env, "GET", P + "/arrivals")
    detail = call(env, "GET", R)
    assert listing.status_code == detail.status_code == 200
    (item,) = listing.json()["items"]
    body = detail.json()
    for row in (item, body):
        assert row["reservationId"] == "A"
        assert row["readiness"] == ("not-ready" if reason else "ready")
        assert row["priority"] == ("urgent" if reason else "normal")
        assert row["reasonCodes"] == ([reason] if reason else [])
    assert body["recommendedAction"] == action
    kind = "assignment" if reason == "unassigned" else "housekeeping"
    condition = body["conditions"][kind]
    status = "unmet" if kind == "assignment" else "unknown"
    assert condition["status"] == (status if reason else "met")
    assert condition["reasonCode"] == reason
    assert env.snapshot(*tables) == before
