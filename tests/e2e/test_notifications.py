"""SC-58 · U12 운영자 알림의 지점 경계와 최신 30건."""
from datetime import datetime, timezone

from test_operator import P, call


def test_u12_notifications(env):
    path = P + "/notifications"
    response = call(env, "GET", path)
    assert response.status_code == 200
    assert response.json() == {"items": []}
    assert call(env, "GET", path, actor="unauthorized").status_code == 401
    assert call(env, "GET", "/properties/p2/notifications").status_code == 403
    for subscriber in ("readiness", "room-change"):
        env.control("app", "pause-subscriber", subscriber=subscriber)

    def insert(producer, event, prop, kind, at):
        env.sql(
            """INSERT INTO event_inbox
            (producer,event_id,property_id,event_type,envelope_json,received_at)
            VALUES (%s,%s,%s,%s,JSON_OBJECT('data',JSON_OBJECT(
            'roomId','1203','cleaned',false,'inspected',true,'outOfService',false,
            'assigneeId','private')), %s)""",
            (producer, event, prop, kind, at),
        )

    for i in range(31):
        insert("housekeeping", f"h{i:02}", "p1", "RoomConditionChanged", "2026-12-16 06:30:00")
    insert("housekeeping", "other", "p2", "RoomConditionChanged", "2026-12-16 06:31:00")
    insert("readiness", "local", "p1", "ReadinessCheckCompleted", "2026-12-16 06:31:00")
    insert("housekeeping", "latest", "p1", "RoomConditionChanged", "2026-12-16 06:31:00")
    items = call(env, "GET", path).json()["items"]
    assert [row["eventId"] for row in items] == ["latest"] + [f"h{i:02}" for i in range(29)]
    at = items[0]["receivedAt"]
    assert datetime.fromisoformat(at.replace("Z", "+00:00")) == datetime(2026, 12, 16, 6, 31, tzinfo=timezone.utc)
    assert items[0] == dict(
        eventId="latest", producer="housekeeping", eventType="RoomConditionChanged",
        receivedAt=at, reservationId=None, roomId="1203", cleaned=False, inspected=True,
        outOfService=False,
    )
