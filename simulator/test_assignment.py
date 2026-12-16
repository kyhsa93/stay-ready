from concurrent.futures import ThreadPoolExecutor
import json
import requests
import pymysql
from simulator.runtime import Runtime, running
from tests.e2e.test_services import seed, COMMANDS, P, assert_effect


def test_assignment(env):
    seed(env)
    runtime = Runtime(env.variables)
    _, path, body, _ = COMMANDS[1]
    url = env.urls["pms"] + P + path
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}

    def put(changes):
        return requests.put(url, json=dict(body, **changes), headers=headers, timeout=4)

    with running(runtime):
        tables = (
            "mock_reservation",
            "mock_assignment",
            "mock_command_receipt",
            "event_outbox",
        )
        before = env.snapshot(*tables)
        for invalid in (
            dict(expectedReservationVersion=11),
            dict(checkOutDate="2026-12-17"),
            dict(roomId="absent"),
        ):
            assert put(invalid).status_code == 409
        real = runtime.effects["assignment-changes"]

        def rollback(*args):
            real(*args)
            raise pymysql.OperationalError(999, "test")

        runtime.effects["assignment-changes"] = rollback
        assert put({}).status_code == 503
        assert env.snapshot(*tables) == before
        runtime.effects["assignment-changes"] = real
        with ThreadPoolExecutor(2) as pool:
            pair = list(pool.map(put, [{}, {}]))
        assert sorted(r.status_code for r in pair) == [200, 201]
        assert (
            pair[0].json() == pair[1].json() and pair[0].json()["status"] == "succeeded"
        )
        assert_effect(env, "pms", path, 0)
        assert put(dict(roomId="1203")).status_code == 409
        env.sql("UPDATE mock_reservation SET status='cancelled'")
        assert put({}).json() == pair[0].json()
        assert requests.get(url, headers=headers, timeout=2).json() == pair[0].json()
        assert (
            requests.put(
                url + "2",
                json=dict(body, expectedReservationVersion=13),
                headers=headers,
                timeout=2,
            ).status_code
            == 409
        )
        (event,) = env.sql("SELECT envelope_json FROM event_outbox")
        assert json.loads(event["envelope_json"])["data"]["previousRoomId"] == "1203"


def test_competing_reservations(env):
    seed(env)
    env.sql(
        """INSERT INTO mock_reservation VALUES
        ('p1','B',12,1,'confirmed','standard','2026-12-17 07:00:00','2026-12-17','2026-12-19',UTC_TIMESTAMP())"""
    )

    def put(res):
        body = COMMANDS[1][2].copy()
        if res == "B":
            body.update(checkInDate="2026-12-17", checkOutDate="2026-12-19")
        return requests.put(
            env.urls["pms"] + P + f"/reservations/{res}/assignment-changes/key-{res}",
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            json=body,
            timeout=4,
        )

    with running(Runtime(env.variables)):
        with ThreadPoolExecutor(2) as pool:
            pair = list(pool.map(put, ["A", "B"]))
        assert sorted(r.status_code for r in pair) == [201, 409]
        assert len(env.sql("SELECT * FROM mock_assignment WHERE room_id='1205'")) == 1
        assert len(env.sql("SELECT * FROM event_outbox")) == 1
