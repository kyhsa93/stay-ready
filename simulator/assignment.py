from .commands import OperationConflict


def lock_assignment(db, prop, rid, room, version):
    db.execute(
        """SELECT assignment_version, status, check_in_date, check_out_date,
        UTC_TIMESTAMP(6) AS now_at FROM mock_reservation
        WHERE property_id=%s AND reservation_id=%s FOR UPDATE""",
        (prop, rid),
    )
    current = db.fetchone()
    if (
        not current
        or current["status"] != "confirmed"
        or current["assignment_version"] != version
    ):
        raise OperationConflict("현재 예약과 배정 요청이 일치하지 않습니다")
    start, end = current["check_in_date"], current["check_out_date"]
    db.execute(
        "SELECT room_id FROM mock_room WHERE property_id=%s AND room_id=%s FOR UPDATE",
        (prop, room),
    )
    if not db.fetchone():
        raise OperationConflict("객실을 찾을 수 없습니다")
    db.execute(
        """SELECT a.room_id,a.reservation_id,a.starts_on,a.ends_on FROM mock_assignment a
        JOIN mock_reservation r USING(property_id,reservation_id)
        WHERE a.property_id=%s AND r.status='confirmed'
        AND (a.reservation_id=%s OR a.room_id=%s) AND a.starts_on<%s AND a.ends_on>%s
        ORDER BY a.starts_on,a.segment_id""",
        (prop, rid, room, end, start),
    )
    expected = start
    for segment in db.fetchall():
        if (
            segment["room_id"] != room
            or segment["reservation_id"] != rid
            or max(start, segment["starts_on"]) != expected
        ):
            raise OperationConflict("객실 배정에 중복 또는 공백이 있습니다")
        expected = min(end, segment["ends_on"])
    if expected != end:
        raise OperationConflict("전 기간 배정을 확인할 수 없습니다")
    return current
