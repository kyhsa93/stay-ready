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
