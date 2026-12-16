from concurrent.futures import ThreadPoolExecutor
import requests
from simulator.runtime import Runtime, running
from simulator.commands import WHERE
from tests.e2e.conftest import env, mysql_server
from tests.e2e.test_services import COMMANDS, P


def test_receipts(env):
    runtime = Runtime(env.variables)
    worker = {"Authorization": "Bearer " + env.tokens["worker"]}
    with running(runtime):
        for service, path, body, _ in COMMANDS[1:]:
            url = env.urls[service] + P + path

            def put(data):
                return requests.put(url, json=data, headers=worker, timeout=3)

            assert requests.get(url, headers=worker, timeout=3).status_code == 404
            assert requests.put(url, json=body, timeout=3).status_code == 401
            assert (
                requests.put(
                    url,
                    json=body,
                    headers={"Authorization": "Bearer " + env.tokens["operator"]},
                    timeout=3,
                ).status_code
                == 403
            )
            assert put({}).status_code == 400
            if service == "housekeeping":
                tables = (
                    "mock_command_receipt",
                    "mock_housekeeping_alert",
                    "event_outbox",
                )
                before = env.snapshot(*tables)
                for invalid in (
                    "20261216T1600+09:00",
                    "2026-12-16T16:00+09:00",
                    "16:00:00+09:00",
                    "2026-02-30T16:00:00Z",
                    "2026-12-16T16:00:00",
                    "2026-12-16T16:00:00+09:60",
                ):
                    assert put(dict(body, checkInAt=invalid)).status_code == 400
                    assert env.snapshot(*tables) == before
            with ThreadPoolExecutor(2) as pool:
                pair = list(pool.map(put, [body, body]))
            assert sorted(r.status_code for r in pair) == [200, 201]
            assert (
                next(r for r in pair if r.status_code == 201).headers["Location"]
                == P + path
            )
            assert pair[0].json() == pair[1].json()
            assert pair[0].json()["status"] == "pending"
            before = env.snapshot("mock_command_receipt")
            assert put(dict(body, roomId="other")).status_code == 409
            assert requests.get(url, headers=worker, timeout=3).json() == pair[0].json()
            assert env.snapshot("mock_command_receipt") == before


def test_restore(env):
    runtime = Runtime(env.variables)
    effects = []

    def success(db, identity, reservation, body):
        effects.append(identity)
        db.execute(
            """UPDATE mock_command_receipt SET status='succeeded',result_json=JSON_OBJECT('noticeId','n1')"""
            + WHERE,
            identity,
        )

    runtime.effects["guest-notices"] = success
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}
    _, path, body, _ = COMMANDS[4]
    url = env.urls["messaging"] + P + path
    with running(runtime):
        for prop in ["p1", "p2"]:
            requests.put(
                url.replace("/p1/", f"/{prop}/"), json=body, headers=headers, timeout=3
            ).close()
    with running(Runtime(env.variables)):
        recovered = requests.get(url, headers=headers, timeout=3)
        assert recovered.status_code == 200 and recovered.json()["noticeId"] == "n1"
        replay = requests.put(url, json=body, headers=headers, timeout=3)
        assert replay.status_code == 200 and replay.json() == recovered.json()
    assert effects == [("messaging", "p1", "k4"), ("messaging", "p2", "k4")]
