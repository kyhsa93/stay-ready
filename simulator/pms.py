from datetime import date, timezone
from urllib.parse import parse_qs, urlsplit


def arrivals(runtime, request):
    try:
        params = parse_qs(
            urlsplit(request.path).query, keep_blank_values=True, strict_parsing=True
        )
        if params.keys() - {"arrivalDate", "limit", "cursor"} or any(
            len(values) != 1 for values in params.values()
        ):
            raise ValueError
        day = params["arrivalDate"][0]
        if date.fromisoformat(day).isoformat() != day:
            raise ValueError
    except (ValueError, KeyError):
        return (
            400,
            {
                "code": "invalid-parameter",
                "message": "입실일과 페이지 인자를 확인하세요",
            },
            {},
        )

    def load():
        with runtime.transaction() as db:
            db.execute(
                """SELECT reservation_id,status,reservation_version,check_in_at,check_out_date,required_grade
                FROM mock_reservation WHERE property_id=%s AND check_in_date=%s ORDER BY reservation_id""",
                (request.property_id, day),
            )
            items = [summary(row) for row in db.fetchall()]
        return dict(
            sourceVersion=None, observedAt=runtime.clock.isoformat(), items=items
        )

    return runtime.snapshots["pms"].page(
        request.property_id,
        request.resource,
        {"arrivalDate": day},
        load,
        limit=params.get("limit", [50])[0],
        cursor=params.get("cursor", [None])[0],
    )


def summary(row):
    return dict(
        id=row["reservation_id"],
        status=row["status"],
        reservationVersion=row["reservation_version"],
        checkInAt=row["check_in_at"].replace(tzinfo=timezone.utc).isoformat(),
        checkOutDate=row["check_out_date"].isoformat(),
        requiredRoomGrade=row["required_grade"],
    )


def period(room, start, end):
    return dict(roomId=room, startsOn=start.isoformat(), endsOn=end.isoformat())


def reservation(runtime, property_id, reservation_id):
    with runtime.transaction() as db:
        db.execute(
            """SELECT r.*, a.segment_id,a.room_id,a.starts_on,a.ends_on,
              GREATEST(a.starts_on,b.starts_on) AS overlap_start,
              LEAST(a.ends_on,b.ends_on) AS overlap_end
            FROM mock_reservation r
            LEFT JOIN mock_assignment a USING(property_id,reservation_id)
            LEFT JOIN (mock_assignment b JOIN mock_reservation other
                ON other.property_id=b.property_id AND other.reservation_id=b.reservation_id
                AND other.status='confirmed')
              ON b.property_id=a.property_id AND b.room_id=a.room_id
              AND b.reservation_id<>a.reservation_id
              AND b.starts_on<a.ends_on AND b.ends_on>a.starts_on
            WHERE r.property_id=%s AND r.reservation_id=%s
            ORDER BY a.starts_on,a.segment_id,overlap_start,overlap_end""",
            (property_id, reservation_id),
        )
        rows = db.fetchall()
    if not rows:
        return 404, dict(code="resource-not-found", message="예약이 없습니다"), {}
    first = rows[0]
    segments = {}
    overlaps = []
    for row in rows:
        if row["segment_id"] is None:
            continue
        room = row["room_id"]
        segments[row["segment_id"]] = period(room, row["starts_on"], row["ends_on"])
        if row["overlap_start"] is not None:
            overlaps.append(period(room, row["overlap_start"], row["overlap_end"]))
    return (
        200,
        dict(
            summary(first),
            sourceVersion=first["reservation_version"],
            observedAt=first["observed_at"].replace(tzinfo=timezone.utc).isoformat(),
            assignmentVersion=first["assignment_version"],
            assignments=list(segments.values()),
            overlaps=overlaps,
        ),
        {},
    )


def available_rooms(runtime, request):
    try:
        params = parse_qs(
            urlsplit(request.path).query, keep_blank_values=True, strict_parsing=True
        )
        required = {"grade", "checkInDate", "checkOutDate"}
        if params.keys() - required - {"limit", "cursor"} or any(
            len(values) != 1 for values in params.values()
        ):
            raise ValueError
        filters = {key: params[key][0] for key in required}
        start, end = filters["checkInDate"], filters["checkOutDate"]
        if (
            not filters["grade"].strip()
            or start >= end
            or any(date.fromisoformat(d).isoformat() != d for d in (start, end))
        ):
            raise ValueError
    except (ValueError, KeyError):
        return (
            400,
            dict(
                code="invalid-parameter", message="객실 등급과 숙박 기간을 확인하세요"
            ),
            {},
        )

    def load():
        with runtime.transaction() as db:
            db.execute(
                """SELECT room.room_id AS roomId,room.grade
                FROM mock_room room
                WHERE room.property_id=%s AND room.grade=%s
                AND NOT EXISTS (
                    SELECT 1 FROM mock_assignment a
                    JOIN mock_reservation r USING(property_id,reservation_id)
                    WHERE a.property_id=room.property_id AND a.room_id=room.room_id
                    AND r.status='confirmed' AND a.starts_on<%s AND a.ends_on>%s
                ) ORDER BY room.room_id""",
                (request.property_id, filters["grade"], end, start),
            )
            return dict(
                sourceVersion=None,
                observedAt=runtime.clock.isoformat(),
                items=list(db.fetchall()),
            )

    return runtime.snapshots["pms"].page(
        request.property_id,
        request.resource,
        filters,
        load,
        limit=params.get("limit", [50])[0],
        cursor=params.get("cursor", [None])[0],
    )
