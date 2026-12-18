"""SC-11·58 예약 이력과 외부 알림의 사건 단위 일치."""

from test_operator import P, arrival, call
from test_webhooks import CASES, envelope, send


def test_event_history(env):
    for subscriber in ("readiness", "room-change"):
        env.control("app", "pause-subscriber", subscriber=subscriber)
    arrival(env)
    arrival(env, site="p2")
    path = P + "/reservations/A/history"
    for index, case in enumerate(CASES):
        body = envelope(case)
        body["eventId"] = f"event-{index}" if index in (1, 2, 5) else "shared"
        assert send(env, body).status_code == 202
        assert send(env, body).status_code == 202

    env.sql("UPDATE arrival SET room_id='1205' WHERE property_id='p1' AND reservation_id='A'")
    arrival(env, "B")
    env.sql("""INSERT INTO operation
        (operation_key,property_id,reservation_id,kind,basis_version,target_ref,request_json,status,created_at,updated_at)
        VALUES ('k1','p1','A','guest-notice',8,'1205',JSON_OBJECT(),'succeeded',NOW(),NOW())""")
    env.sql("""INSERT INTO reservation_history
        (property_id,reservation_id,operation_key,occurred_at,kind,result)
        VALUES ('p1','A','k1',NOW(),'guest-notice','transient-failure'),
               ('p1','A','k1',NOW(),'guest-notice','succeeded'),
               ('p1','A',NULL,NOW(),'room-change','rechecking'),
               ('p1','A',NULL,NOW(),'reservation','cancelled')""")

    assert call(env, "GET", path, actor="unauthorized").status_code == 401
    assert call(env, "GET", path.replace("p1", "p2")).status_code == 403
    assert not call(env, "GET", path.replace("p1", "p2"), actor="both").json()["items"]
    assert not call(env, "GET", path.replace("/A/", "/B/")).json()["items"]
    alerts = call(env, "GET", P + "/notifications").json()["items"]
    assert {event["eventType"] for event in alerts} == {case[1] for case in CASES}
    items = []
    params = {"limit": 1}
    for _ in range(10):
        response = call(env, "GET", path, params=params)
        assert response.status_code == 200
        page = response.json()
        row, = page["items"]
        items.append(row)
        if not page["nextCursor"]:
            break
        params["cursor"] = page["nextCursor"]
        assert call(env, "GET", path.replace("/A/", "/B/"), params=params).status_code == 400
    else:
        raise AssertionError("이력 커서가 종료되지 않음")
    assert [row["result"] for row in items if not row.get("event")] == ["transient-failure"]
    external = [row for row in items if row.get("event")]
    assert [row["event"] for row in external] == alerts
    for row in external:
        assert row["kind"] == "external-event" and row["result"] == "received"
        assert row["occurredAt"] == row["event"]["receivedAt"]
    move = next(event for event in alerts if event["eventType"] == "AssignmentChanged")
    assert (move["previousRoomId"], move["roomId"]) == ("1203", "1205")
