from concurrent.futures import ThreadPoolExecutor
import json
import requests
import pytest
from simulator.runtime import Runtime, running
from tests.e2e.test_services import seed, COMMANDS, P


def control(env, action, service="access", actor="worker", **details):
    return env.request(
        service,
        "POST",
        "/__control",
        actor=actor,
        json=dict(service=service, action=action, details=details),
    )


def test_control_auth_and_source(env):
    seed(env)
    with running(Runtime(env.variables)):
        assert control(env, "received-requests").status_code == 404
    with running(Runtime(dict(env.variables, E2E_CONTROL_ENABLED="1"))):
        assert control(env, "received-requests", actor="operator").status_code == 403
        assert (
            control(env, "received-requests", actor="unauthorized").status_code == 401
        )
        assert control(env, "received-requests").json() == []
        reply = control(
            env,
            "set-room-condition",
            service="housekeeping",
            propertyId="p1",
            roomId="1203",
            cleaned=True,
            inspected=True,
            outOfService=True,
        )
        assert reply.status_code == 200
        assert env.sql(
            "SELECT out_of_service FROM mock_room_condition WHERE room_id='1203'"
        ) == [{"out_of_service": 1}]
        (event,) = env.sql("SELECT envelope_json FROM event_outbox")
        assert json.loads(event["envelope_json"])["eventId"] == reply.json()["eventId"]
        assert control(
            env, "fail-next", method="GET", path=P + "/grants", status=503
        ).ok
        assert (
            env.request("access", "GET", P + "/grants", actor="worker").status_code
            == 503
        )
        assert (
            control(env, "received-requests", pathPrefix=P).json()[0]["status"] == 503
        )


@pytest.mark.parametrize("failure", [409, 503])
def test_scan(env, failure):
    seed(env)
    env.sql(
        """INSERT INTO mock_access_grant VALUES('p1','g-new','A',7,'1203','new',NULL,UTC_TIMESTAMP(),NULL,1)"""
    )

    def read(cursor=None):
        return env.request(
            "access",
            "GET",
            P + "/grants",
            actor="worker",
            params=dict(reservationId="A", limit=1, cursor=cursor),
        )

    with running(Runtime(dict(env.variables, E2E_CONTROL_ENABLED="1"))):
        assert control(
            env, "fail-grant-continuation", status=failure, holdRetry=True
        ).ok
        first = read().json()
        assert read(first["nextCursor"]).status_code == failure
        assert control(env, "await-grant-continuation-failure").ok
        with ThreadPoolExecutor(1) as pool:
            resumed = pool.submit(read)
            assert control(env, "release-grant-scan").ok
            fresh = resumed.result().json()
        assert fresh["snapshotId"] != first["snapshotId"]
        calls = control(env, "grant-list-request-log", reservationId="A").json()
        assert (
            calls[1]["cursor"] == calls[0]["nextCursor"] and calls[2]["cursor"] is None
        )


@pytest.mark.parametrize("outcome", ["pending", "timeout"])
def test_pause(env, outcome):
    seed(env, 8)
    _, path, body, _ = COMMANDS[3]
    with running(Runtime(dict(env.variables, E2E_CONTROL_ENABLED="1"))):
        assert control(
            env, "hold-command-response", kind="access-grant", outcome=outcome
        ).ok
        with ThreadPoolExecutor(1) as pool:
            reply = pool.submit(
                env.request, "access", "PUT", P + path, actor="worker", json=body
            )
            env.until(lambda: env.sql("SELECT event_id FROM event_outbox"))
            assert not reply.done()
            assert control(
                env, "release-command-response", operationKey="k3", outcome=outcome
            ).ok
            if outcome == "pending":
                assert reply.result().json()["status"] == "pending"
            else:
                with pytest.raises(requests.ConnectionError):
                    reply.result()
        assert (
            env.request("access", "GET", P + path, actor="worker").json()["status"]
            == "succeeded"
        )


def test_pms_rejects_invalid_or_overlapping_changes(env):
    seed(env)
    env.sql(
        """INSERT INTO mock_reservation VALUES
        ('p1','B',1,1,'confirmed','standard','2026-12-17 07:00:00',
         '2026-12-17','2026-12-19',UTC_TIMESTAMP())"""
    )
    env.sql(
        """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
        VALUES ('p1','B','1205','2026-12-17','2026-12-19','import')"""
    )
    tables = ("mock_reservation", "mock_assignment", "event_outbox")
    before = env.snapshot(*tables)
    target = dict(propertyId="p1", reservationId="A", expectedReservationVersion=12)
    with running(Runtime(dict(env.variables, E2E_CONTROL_ENABLED="1"))):
        for action, changes in (
            ("change-reservation", dict(checkInAt="2026-12-16T07:00:00Z")),
            ("change-reservation", dict(checkInAt="2026-12-16T16:30:00")),
            ("change-reservation", dict(checkInAt="2026-12-16T16:30:00Z")),
            ("change-assignment", dict(roomId="1203")),
            ("change-assignment", dict(roomId="1205")),
            ("cancel-reservation", dict(expectedReservationVersion=12.0)),
            ("cancel-reservation", dict(roomId="1203")),
        ):
            response = control(env, action, service="pms", **(target | changes))
            assert response.status_code == 400, response.text
        assert env.snapshot(*tables) == before


def test_generator_state_and_version_guard(env):
    seed(env)
    env.sql("INSERT INTO mock_room VALUES ('p2','2203','2203','standard')")
    env.sql("INSERT INTO mock_room_condition VALUES ('p2','2203',1,1,0,'staff',1,UTC_TIMESTAMP())")
    runtime = Runtime(dict(env.variables, E2E_CONTROL_ENABLED="1", SIM_PROPERTIES='["p1"]'))
    with running(runtime):
        def state(**kwargs):
            return control(env, "generator-state", service="pms", **kwargs)

        assert state(actor="operator").status_code == 403
        assert state(actor="unauthorized").status_code == 401
        assert state(propertyId="p2").status_code == 400
        snapshot = state().json()
        assert snapshot["pending"] == snapshot["failed"] == 0
        assert snapshot["reservations"] == [dict(
            propertyId="p1", reservationId="A", status="confirmed", reservationVersion=12,
            checkInAt="2026-12-16T16:00:00+09:00", checkOutDate="2026-12-18",
            roomId="1203", requiredRoomGrade="standard",
        )]
        assert [room["roomId"] for room in snapshot["rooms"]] == ["1203", "1205"]
        assert snapshot["rooms"][0]["occupied"] == [["2026-12-16", "2026-12-18"]]
        assert snapshot["rooms"][1]["occupied"] == []

        def change(version, fault):
            return control(env, "set-room-condition", service="housekeeping", propertyId="p1",
                           roomId="1203", cleaned=True, inspected=True, outOfService=fault,
                           expectedSourceVersion=version)

        assert change(1, False).status_code == 400
        assert change(True, True).status_code == 400
        assert change(1, True).status_code == 200
        assert change(1, False).status_code == 400
        assert change(2, True).status_code == 400
        env.sql("UPDATE event_outbox SET delivery_attempts=1")
        result = state().json()
        assert result["rooms"][0]["sourceVersion"] == 2
        assert result["rooms"][0]["outOfService"] is True
        assert result["pending"] == result["failed"] == 1
