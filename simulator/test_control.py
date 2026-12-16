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
