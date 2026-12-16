import json
from functools import partial
from concurrent.futures import ThreadPoolExecutor
from simulator.messaging import send_notice
from tests.e2e.test_services import COMMANDS, P, assert_effect
import requests

from simulator.runtime import Runtime, running
from tests.e2e.test_services import seed


def test_notices(env):
    seed(env)
    runtime = Runtime(env.variables)
    env.sql("""INSERT INTO mock_guest_notice
        (property_id,operation_key,reservation_id,assignment_version,room_id,notice_kind,status,retryable,notice_id,dispatched_at,source_version)
        VALUES ('p1','a','A',7,'1203','initial','succeeded',NULL,'n1',UTC_TIMESTAMP(),1),
        ('p1','b','A',7,'1203','room-change','pending',NULL,NULL,NULL,1),
        ('p1','c','A',8,'1205','room-change','failed',1,NULL,NULL,1)""")

    def get(prop="p1", **args):
        return requests.get(
            env.urls["messaging"] + f"/api/v1/properties/{prop}/notices",
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            params=dict({"reservationId": "A", "assignmentVersion": 7}, **args),
            timeout=2,
        )

    with running(runtime):
        before = env.snapshot("mock_guest_notice")
        for bad in [None, "", -1, "a", [7, 8]]:
            assert get(assignmentVersion=bad).status_code == 400
        for response in [get("p2"), get(reservationId="B"), get(assignmentVersion=9)]:
            assert response.json()["items"] == []
        failed = dict(operationKey="c", roomId="1205", status="failed", retryable=True)
        assert get(assignmentVersion=8).json()["items"] == [failed]
        first = get(limit=1).json()
        assert first["items"] == [
            dict(
                operationKey="a",
                roomId="1203",
                status="succeeded",
                noticeId="n1",
                dispatchedAt="2026-12-16T06:30:00+00:00",
            )
        ]
        cursor = first["nextCursor"]
        assert get(cursor=cursor, assignmentVersion=8).status_code == 400
        assert env.snapshot("mock_guest_notice") == before
        env.sql(
            "UPDATE mock_guest_notice SET status='failed',retryable=0 WHERE operation_key='b'"
        )
        last = get(cursor=cursor).json()
        assert last["snapshotId"] == first["snapshotId"] and last["nextCursor"] is None
        assert last["items"] == [
            dict(operationKey="b", roomId="1203", status="pending")
        ]
        assert get().json()["items"][1]["retryable"] is False
        runtime.snapshots["messaging"].expire(first["snapshotId"])
        assert get(cursor=cursor).status_code == 409


def test_send(env):
    seed(env, 8)
    _, path, body, _ = COMMANDS[4]
    url = env.urls["messaging"] + P + path
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}

    def put(target=url, **changes):
        return requests.put(
            target, json=dict(body, **changes), headers=headers, timeout=4
        )

    with running(Runtime(env.variables)):
        assert put(roomId="1203").status_code == 409
        assert put(assignmentVersion=7).status_code == 409
        assert not env.sql("SELECT * FROM mock_guest_notice")
        with ThreadPoolExecutor(2) as pool:
            pair = list(pool.map(put, [url, url]))
        assert sorted(r.status_code for r in pair) == [200, 201]
        assert pair[0].json() == pair[1].json()
        assert_effect(env, "messaging", path, 0)
        assert put(url + "other", noticeKind="initial").status_code == 409
        (event,) = env.sql("SELECT envelope_json FROM event_outbox")
        data = json.loads(event["envelope_json"])["data"]
        assert data["noticeId"] == pair[0].json()["noticeId"]
        assert data["roomId"] == "1205" and data["operationKey"] == "k4"
        assert len(env.sql("SELECT * FROM mock_guest_notice")) == 1


def test_send_failure(env):
    seed(env, 8)
    runtime = Runtime(env.variables)
    runtime.effects["guest-notices"] = partial(
        send_notice, failure=("unavailable", True)
    )
    _, path, body, _ = COMMANDS[4]
    url = env.urls["messaging"] + P + path
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}
    with running(runtime):
        for code in (201, 200):
            response = requests.put(url, json=body, headers=headers, timeout=3)
            assert response.status_code == code
            result = response.json()
            assert (
                result["status"] == "failed"
                and result["retryable"]
                and "noticeId" not in result
            )
        assert env.sql(
            "SELECT status,notice_id,dispatched_at,retryable FROM mock_guest_notice"
        ) == [dict(status="failed", notice_id=None, dispatched_at=None, retryable=1)]
        assert not env.sql("SELECT * FROM event_outbox")
