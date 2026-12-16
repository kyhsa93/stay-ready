from datetime import datetime, timezone

from .commands import OperationConflict, succeed


def condition(runtime, property_id, room_id):
    with runtime.transaction() as db:
        db.execute(
            """SELECT cleaned, inspected, out_of_service, assignee_id, source_version, observed_at
               FROM mock_room_condition WHERE property_id=%s AND room_id=%s""",
            (property_id, room_id),
        )
        row = db.fetchone()
    if not row:
        return (
            404,
            dict(code="resource-not-found", message="객실 정비 기록이 없습니다"),
            {},
        )
    return (
        200,
        dict(
            cleaned=bool(row["cleaned"]),
            inspected=bool(row["inspected"]),
            outOfService=bool(row["out_of_service"]),
            assigneeId=row["assignee_id"],
            sourceVersion=row["source_version"],
            observedAt=row["observed_at"].replace(tzinfo=timezone.utc).isoformat(),
        ),
        {},
    )


def alert(db, identity, reservation, body):
    _, prop, key = identity
    rid, room = body["reservationId"], body["roomId"]
    problem, priority = body["problemId"], body["priority"]
    db.execute(
        """SELECT status,check_in_at FROM mock_reservation
        WHERE property_id=%s AND reservation_id=%s FOR UPDATE""",
        (prop, rid),
    )
    row = db.fetchone()
    if (
        not row
        or row["status"] != "confirmed"
        or row["check_in_at"].replace(tzinfo=timezone.utc)
        != datetime.fromisoformat(body["checkInAt"].upper())
    ):
        raise OperationConflict("예약 또는 입실 시각이 일치하지 않습니다")
    db.execute(
        """SELECT c.assignee_id FROM mock_room_condition c
        JOIN mock_assignment a USING(property_id,room_id)
        JOIN mock_reservation r USING(property_id,reservation_id)
        WHERE c.property_id=%s AND c.room_id=%s AND a.reservation_id=%s
        AND a.starts_on<=r.check_in_date AND a.ends_on>r.check_in_date FOR UPDATE""",
        (prop, room, rid),
    )
    target = db.fetchone()
    if not target or not target["assignee_id"]:
        raise OperationConflict("해당 객실의 정비 담당자를 찾을 수 없습니다")
    db.execute(
        """SELECT operation_key FROM mock_housekeeping_alert
        WHERE property_id=%s AND reservation_id=%s AND problem_id=%s AND priority=%s""",
        (prop, rid, problem, priority),
    )
    if db.fetchone():
        raise OperationConflict("이 문제의 해당 단계 알림이 이미 발송되었습니다")
    db.execute(
        """INSERT INTO mock_housekeeping_alert
        (property_id,operation_key,problem_id,reservation_id,room_id,assignee_id,priority,sent_at)
        VALUES (%s,%s,%s,%s,%s,%s,%s,UTC_TIMESTAMP(6))""",
        (prop, key, problem, rid, room, target["assignee_id"], priority),
    )
    succeed(db, identity, {})
