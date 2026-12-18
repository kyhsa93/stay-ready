"""TC-60 원객실의 출입 권한 회수와 재발급."""

from concurrent.futures import ThreadPoolExecutor

import requests

from simulator.runtime import Runtime, running
from test_services import COMMANDS, P, seed


def test_access_reissue(env):
    seed(env)
    base = env.urls["access"] + P
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}
    _, revoke, old, _ = COMMANDS[2]
    _, prepare, new, _ = COMMANDS[3]
    body = dict(new, assignmentVersion=7, roomId="1203")

    def put(path, payload=body):
        return requests.put(base + path, headers=headers, json=payload, timeout=5)

    with running(Runtime(env.variables)):
        assert put(revoke, old).status_code == 201
        with ThreadPoolExecutor(2) as pool:
            results = list(pool.map(put, (prepare, prepare + "-race")))
        assert sorted(r.status_code for r in results) == [201, 409]
        winner = next(r for r in results if r.status_code == 201)
        key = winner.url.removeprefix(base)
        grant = winner.json()["grantId"]
        assert grant != "g-old"
        assert put(revoke + "-again", dict(old, grantId=grant)).status_code == 201
        before = env.snapshot("mock_access_grant", "event_outbox")
        replay = put(key)
        assert replay.status_code == 200 and replay.json() == winner.json()
        assert env.snapshot(*before) == before
        again = put(prepare + "-again")
        assert again.status_code == 201
        latest = again.json()["grantId"]
        assert latest not in ("g-old", grant)
        rows = env.sql("SELECT grant_id,revoked_at FROM mock_access_grant WHERE assignment_version=7")
        assert {r["grant_id"] for r in rows if r["revoked_at"]} == {"g-old", grant}
        assert [r["grant_id"] for r in rows if not r["revoked_at"]] == [latest]
