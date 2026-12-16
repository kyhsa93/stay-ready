import json
from concurrent.futures import ThreadPoolExecutor

from tests.e2e.test_services import COMMANDS, P, assert_effect
import requests

from simulator.runtime import Runtime, running
from tests.e2e.test_services import seed


def test_grants(env):
    seed(env)
    runtime = Runtime(env.variables)
    env.sql(
        """INSERT INTO mock_access_grant(property_id,grant_id,reservation_id,assignment_version,room_id,prepare_key,prepared_at,source_version)
        VALUES ('p1','g-new','A',8,'1205','new',UTC_TIMESTAMP(),1)"""
    )

    def get(prop="p1", **params):
        return requests.get(
            env.urls["access"] + f"/api/v1/properties/{prop}/grants",
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            params=dict({"reservationId": "A"}, **params),
            timeout=2,
        )

    with running(runtime):
        for bad in (
            dict(reservationId=""),
            dict(reservationId=None),
            dict(assignmentVersion=-1),
            dict(assignmentVersion="1.0"),
            dict(assignmentVersion=[7, 8]),
        ):
            assert get(**bad).status_code == 400
        first = get(limit=1).json()
        cursor = first["nextCursor"]
        assert cursor
        env.sql(
            "UPDATE mock_access_grant SET revoke_key='k',revoked_at=UTC_TIMESTAMP() WHERE grant_id='g-old'"
        )
        before = env.snapshot("mock_access_grant")
        old = dict(
            grantId="g-old", roomId="1203", assignmentVersion=7, status="revoked"
        )
        new = dict(grantId="g-new", roomId="1205", assignmentVersion=8, status="active")
        assert first["items"] == [new]
        assert get().json()["items"] == [new, old]
        assert get(assignmentVersion=7).json()["items"] == [old]
        assert get(assignmentVersion=8).json()["items"] == [new]
        assert get(assignmentVersion=9).json()["items"] == []
        assert get("p2").json()["items"] == []
        assert get(reservationId="B").json()["items"] == []
        assert get(cursor=cursor, assignmentVersion=7).status_code == 400
        assert get("p2", cursor=cursor).status_code == 400
        last = get(cursor=cursor).json()
        assert last["snapshotId"] == first["snapshotId"] and last["nextCursor"] is None
        assert last["items"] == [dict(old, status="active")]
        runtime.snapshots["access"].expire(first["snapshotId"])
        assert get(cursor=cursor).status_code == 409
        assert env.snapshot("mock_access_grant") == before


def test_revoke(env):
    seed(env)
    env.sql(
        """INSERT INTO mock_access_grant(property_id,grant_id,reservation_id,assignment_version,room_id,prepare_key,prepared_at,source_version)
        VALUES ('p1','other','A',7,'1203','other',UTC_TIMESTAMP(),1)"""
    )
    _, path, body, _ = COMMANDS[2]
    url = env.urls["access"] + P + path
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}

    def put(target=url, **changes):
        return requests.put(
            target, json=dict(body, **changes), headers=headers, timeout=4
        )

    with running(Runtime(env.variables)):
        tables = ("mock_access_grant", "event_outbox", "mock_command_receipt")
        before = env.snapshot(*tables)
        for change in (
            dict(roomId="1205"),
            dict(reservationId="B"),
            dict(assignmentVersion=8),
            dict(grantId="missing"),
        ):
            assert put(**change).status_code == 409
        assert put(url.replace("/p1/", "/p2/")).status_code == 409
        assert env.snapshot(*tables) == before
        with ThreadPoolExecutor(2) as pool:
            responses = list(pool.map(put, [url, url]))
        assert sorted(r.status_code for r in responses) == [200, 201]
        assert responses[0].json() == responses[1].json()
        assert_effect(env, "access", path, 0)
        assert put(url + "-duplicate").status_code == 409
        assert (
            requests.get(url, headers=headers, timeout=3).json() == responses[0].json()
        )
        assert env.sql(
            "SELECT grant_id FROM mock_access_grant WHERE revoked_at IS NULL"
        ) == [dict(grant_id="other")]
        (event,) = env.sql("SELECT envelope_json FROM event_outbox")
        data = json.loads(event["envelope_json"])
        assert data["sourceVersion"] == 2 and data["sourceId"] == "g-old"
        assert data["data"] == dict(body, operationKey="k2")


def test_prepare(env):
    seed(env, 8)
    _, path, body, _ = COMMANDS[3]
    url = env.urls["access"] + P + path
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}

    def put(target=url, **changes):
        return requests.put(
            target, json=dict(body, **changes), headers=headers, timeout=4
        )

    with running(Runtime(env.variables)):
        tables = ("mock_access_grant", "mock_command_receipt", "event_outbox")
        before = env.snapshot(*tables)
        for invalid in (
            dict(assignmentVersion=9),
            dict(roomId="1203"),
            dict(reservationId="B"),
            dict(checkOutDate="2026-12-19"),
        ):
            assert put(**invalid).status_code == 409
        env.sql("UPDATE mock_reservation SET status='cancelled'")
        assert put().status_code == 409
        env.sql("UPDATE mock_reservation SET status='confirmed'")
        env.sql("DELETE FROM mock_assignment")
        assert put().status_code == 409
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
            VALUES ('p1','A','1205','2026-12-16','2026-12-17','import')"""
        )
        assert put().status_code == 409
        assert env.snapshot(*tables) == before
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
            VALUES ('p1','A','1205','2026-12-17','2026-12-18','import')"""
        )
        with ThreadPoolExecutor(2) as pool:
            pair = list(pool.map(put, [url, url]))
        assert sorted(r.status_code for r in pair) == [200, 201]
        assert pair[0].json() == pair[1].json()
        assert_effect(env, "access", path, 0)
        assert put(url + "-dup").status_code == 409
        (event,) = env.sql("SELECT envelope_json FROM event_outbox")
        grant_id = pair[0].json()["grantId"]
        envelope = json.loads(event["envelope_json"])
        assert envelope["sourceId"] == grant_id
        assert envelope["data"] == dict(
            grantId=grant_id,
            reservationId="A",
            roomId="1205",
            assignmentVersion=8,
            operationKey="k3",
        )
        (receipt,) = env.sql("SELECT request_json FROM mock_command_receipt")
        assert json.loads(receipt["request_json"])["checkOutDate"] == "2026-12-18"
