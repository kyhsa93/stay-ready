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
