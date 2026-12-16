import json
from concurrent.futures import ThreadPoolExecutor

import pytest
import requests

from simulator.commands import succeed
from simulator.runtime import Runtime, running
from tests.e2e.test_services import COMMANDS, P, assert_effect, seed


@pytest.mark.parametrize("service,path,body,table", COMMANDS[1:])
def test_retry(env, service, path, body, table):
    seed(env, body.get("assignmentVersion", 7))
    runtime = Runtime(env.variables)
    key = path.split("/")[-1]
    runtime.command_failures.update({(service, key, n): True for n in [0, 1]})
    alerts = []

    def alert(db, identity, reservation, data):
        alerts.append(identity)
        succeed(db, identity, dict(alertId="a"))

    if service == "housekeeping" and "housekeeping-alerts" not in runtime.effects:
        runtime.effects["housekeeping-alerts"] = alert
    url = env.urls[service] + P + path
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}

    def retry(n):
        return requests.put(f"{url}/retry-attempts/{n}", headers=headers, timeout=4)

    with running(runtime):
        assert retry(1).status_code == 404
        original = env.snapshot(table)
        resp = requests.put(url, json=body, headers=headers, timeout=3)
        assert resp.status_code == 201 and resp.json()["retryable"] is True
        assert retry(0).status_code == 400
        assert retry(2).status_code == 409
        assert retry(1).status_code == 201
        assert retry(1).json()["lastAttemptNo"] == 1
        assert env.snapshot(table) == original
        assert not env.sql("SELECT * FROM event_outbox")
        env.sql("UPDATE mock_reservation SET status='cancelled'")
        assert retry(2).status_code == 409
        env.sql("UPDATE mock_reservation SET status='confirmed'")
        with ThreadPoolExecutor(2) as pool:
            pair = list(pool.map(retry, [2, 2]))
        assert sorted(r.status_code for r in pair) == [200, 201]
        state = pair[0].json()
        assert (
            state == pair[1].json()
            and state["status"] == "succeeded"
            and state["lastAttemptNo"] == 2
        )
        before = env.snapshot(table, "mock_command_receipt")
        assert (
            retry(1).status_code == 200
            and retry(2).status_code == 200
            and retry(3).status_code == 409
        )
        assert env.snapshot(table, "mock_command_receipt") == before
        if (
            service == "housekeeping"
            and runtime.effects["housekeeping-alerts"] is alert
        ):
            assert alerts == [(service, "p1", key)]
        else:
            assert_effect(env, service, path, 2)


@pytest.mark.parametrize(
    "status,retryable", [("pending", None), ("failed", False), ("failed", True)]
)
def test_legacy_receipt(env, status, retryable):
    seed(env)
    service, path, body, table = COMMANDS[2]
    env.sql(
        """INSERT INTO mock_command_receipt(service,property_id,operation_key,request_json,status,retryable,updated_at)
        VALUES ('access','p1','k2',%s,%s,%s,UTC_TIMESTAMP())""",
        (json.dumps(body), status, retryable),
    )
    tables = (table, "mock_command_receipt")
    before = env.snapshot(*tables)
    with running(Runtime(env.variables)):
        response = requests.put(
            env.urls[service] + P + path + "/retry-attempts/1",
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            timeout=3,
        )
        if retryable:
            assert response.status_code == 201
            assert_effect(env, service, path, 1)
        else:
            assert response.status_code == 409
            assert env.snapshot(*tables) == before
