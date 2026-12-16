import requests

from simulator.runtime import Runtime, running
from tests.e2e.test_services import seed


def test_arrivals(env):
    runtime = Runtime(env.variables)
    seed(env)
    for prop, res in [("p1", "B"), ("p2", "C")]:
        env.sql(
            """INSERT INTO mock_reservation VALUES
            (%s,%s,3,2,'cancelled','standard','2026-12-15 16:00:00','2026-12-16','2026-12-18',UTC_TIMESTAMP())""",
            (prop, res),
        )
    headers = {"Authorization": "Bearer " + env.tokens["worker"]}
    day = "2026-12-16"

    def get(prop="p1", **query):
        return requests.get(
            env.urls["pms"] + f"/api/v1/properties/{prop}/reservations",
            headers=headers,
            params=query,
            timeout=2,
        )

    with running(runtime):
        before = env.snapshot("mock_reservation")
        for invalid in (
            {},
            {"arrivalDate": "20261216"},
            {"arrivalDate": "2026-02-30"},
            {"arrivalDate": [day, day]},
            {"arrivalDate": day, "limit": 101},
            {"arrivalDate": day, "cursor": "invalid"},
        ):
            assert get(**invalid).status_code == 400
        for other in ("2026-12-15", "2026-12-17"):
            assert get(arrivalDate=other).json()["items"] == []
        assert [r["id"] for r in get("p2", arrivalDate=day).json()["items"]] == ["C"]
        first = get(arrivalDate=day, limit=1).json()
        assert first["items"] == [
            dict(
                id="A",
                status="confirmed",
                reservationVersion=12,
                checkInAt="2026-12-16T07:00:00+00:00",
                checkOutDate="2026-12-18",
                requiredRoomGrade="standard",
            )
        ]
        assert env.snapshot("mock_reservation") == before
        env.sql(
            "DELETE FROM mock_reservation WHERE property_id='p1' AND reservation_id='B'"
        )
        cursor = first["nextCursor"]
        assert get("p2", arrivalDate=day, cursor=cursor).status_code == 400
        last = get(arrivalDate=day, cursor=cursor).json()
        assert last["snapshotId"] == first["snapshotId"] and last["nextCursor"] is None
        assert [(r["id"], r["status"]) for r in last["items"]] == [("B", "cancelled")]
        runtime.snapshots["pms"].expire(first["snapshotId"])
        assert get(arrivalDate=day, cursor=cursor).status_code == 409
        assert get(arrivalDate=day).json()["items"] == first["items"]


def test_detail(env):
    seed(env)

    def get(prop="p1", reservation="A"):
        return requests.get(
            env.urls["pms"] + f"/api/v1/properties/{prop}/reservations/{reservation}",
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            timeout=2,
        )

    with running(Runtime(env.variables)):
        assert get(prop="p2").status_code == 404
        assert get(reservation="missing").status_code == 404
        full = get().json()
        assert (full["reservationVersion"], full["assignmentVersion"]) == (12, 7)
        assert full["assignments"] == [
            dict(roomId="1203", startsOn="2026-12-16", endsOn="2026-12-18")
        ]
        env.sql(
            """INSERT INTO mock_reservation SELECT property_id,'B',reservation_version,assignment_version,status,required_grade,check_in_at,check_in_date,check_out_date,observed_at FROM mock_reservation WHERE reservation_id='A'"""
        )
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
            VALUES ('p1','B','1203','2026-12-17','2026-12-19','import')"""
        )
        before = env.snapshot("mock_assignment", "mock_reservation")
        assert get().json()["overlaps"] == [
            dict(roomId="1203", startsOn="2026-12-17", endsOn="2026-12-18")
        ]
        assert env.snapshot("mock_assignment", "mock_reservation") == before
        env.sql(
            "UPDATE mock_reservation SET status='cancelled' WHERE reservation_id='B'"
        )
        assert get().json()["overlaps"] == []
        assert get(reservation="B").json()["status"] == "cancelled"
        env.sql("DELETE FROM mock_assignment WHERE reservation_id='A'")
        assert get().json()["assignments"] == []
        env.sql(
            """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
            VALUES ('p1','A','1203','2026-12-16','2026-12-17','import')"""
        )
        assert get().json()["assignments"][0]["endsOn"] == "2026-12-17"


def test_available_rooms(env):
    seed(env)
    runtime = Runtime(env.variables)
    env.sql(
        """INSERT INTO mock_room VALUES
        ('p1','1204','1204','standard'),('p1','1206','1206','suite'),('p2','1207','1207','standard')"""
    )

    def get(**params):
        return requests.get(
            env.urls["pms"] + "/api/v1/properties/p1/available-rooms",
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            params=dict(
                {
                    "grade": "standard",
                    "checkInDate": "2026-12-15",
                    "checkOutDate": "2026-12-17",
                },
                **params,
            ),
            timeout=2,
        )

    with running(runtime):
        before = env.snapshot("mock_assignment", "mock_room", "mock_reservation")
        for bad in (
            dict(grade=""),
            dict(checkInDate="2026-12-17"),
            dict(checkInDate="2026-12-20"),
            dict(checkOutDate="20261218"),
        ):
            assert get(**bad).status_code == 400
        assert get().json()["items"] == [
            dict(roomId=room, grade="standard") for room in ("1204", "1205")
        ]
        for start, end in [("2026-12-15", "2026-12-16"), ("2026-12-18", "2026-12-19")]:
            assert [
                item["roomId"]
                for item in get(checkInDate=start, checkOutDate=end).json()["items"]
            ] == ["1203", "1204", "1205"]
        assert get(grade="other").json()["items"] == []
        first = get(limit=1).json()
        assert (
            env.snapshot("mock_assignment", "mock_room", "mock_reservation") == before
        )
        env.sql("UPDATE mock_reservation SET status='cancelled' WHERE property_id='p1'")
        assert len(get().json()["items"]) == 3
        cursor = first["nextCursor"]
        assert get(grade="suite", cursor=cursor).status_code == 400
        last = get(cursor=cursor).json()
        assert last["items"] == [dict(roomId="1205", grade="standard")]
        assert last["snapshotId"] == first["snapshotId"] and last["nextCursor"] is None
        runtime.snapshots["pms"].expire(first["snapshotId"])
        assert get(cursor=cursor).status_code == 409
