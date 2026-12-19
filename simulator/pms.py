import json
from hashlib import sha256
from .commands import OperationConflict, succeed
from .outbox import enqueue
from datetime import date, datetime, timezone
from zoneinfo import ZoneInfo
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
            observedAt=runtime.observation_time(first["observed_at"]).isoformat(),
            assignmentVersion=first["assignment_version"],
            assignments=list(segments.values()),
            overlaps=overlaps,
        ),
        {},
    )


def example_tag(db, prop, start):
    marker = {"p1": "SAMPLE-1203", "p2": "SAMPLE-801"}.get(prop)
    if marker is None:
        return None
    tag = "-D" + start.replace("-", "")
    db.execute("""SELECT m.reservation_id FROM mock_reservation m
                  JOIN mock_guest_notice n USING(property_id,reservation_id)
                  WHERE m.property_id=%s AND m.check_in_date=%s AND m.reservation_id IN (%s,%s)
                  AND n.operation_key=CONCAT('seed-notice-',m.reservation_id)""",
               (prop, start, marker, marker + tag))
    seed = db.fetchone()
    return seed["reservation_id"][len(marker):] if seed else None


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
        take_candidate(runtime, request.property_id, filters["grade"], start, end)
        with runtime.transaction() as db:
            tag = example_tag(db, request.property_id, start)
            pattern = "^[0-9]+" + tag + "$" if tag is not None else ".*"
            db.execute(
                """SELECT room.room_id AS roomId,room.grade
                FROM mock_room room
                WHERE room.property_id=%s AND room.grade=%s AND room.room_id REGEXP %s
                AND NOT EXISTS (
                    SELECT 1 FROM mock_assignment a
                    JOIN mock_reservation r USING(property_id,reservation_id)
                    WHERE a.property_id=room.property_id AND a.room_id=room.room_id
                    AND r.status='confirmed' AND a.starts_on<%s AND a.ends_on>%s
                ) ORDER BY room.room_id""",
                (request.property_id, filters["grade"], pattern, end, start),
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


def assign(db, identity, reservation_id, body):
    _, prop, key = identity
    room = body["roomId"]
    start, end = body["checkInDate"], body["checkOutDate"]
    db.execute(
        """SELECT *, UTC_TIMESTAMP(6) AS now_at FROM mock_reservation
            WHERE property_id=%s AND reservation_id=%s FOR UPDATE""",
        (prop, reservation_id),
    )
    current = db.fetchone()
    if (
        not current
        or current["status"] != "confirmed"
        or current["reservation_version"] != body["expectedReservationVersion"]
        or current["check_in_date"].isoformat() != start
        or current["check_out_date"].isoformat() != end
    ):
        raise OperationConflict("예약 상태 또는 숙박 기간이 변경되었습니다")
    old = replace_assignment(db, current, room, "approved")
    result = dict(
        roomId=room,
        reservationVersion=current["reservation_version"] + 1,
        assignmentVersion=current["assignment_version"] + 1,
    )
    succeed(db, identity, result)
    enqueue(
        db,
        dict(
            eventId=sha256(json.dumps(identity).encode()).hexdigest(),
            eventType="AssignmentChanged",
            schemaVersion=1,
            producer="pms",
            propertyId=prop,
            sourceId=reservation_id,
            sourceVersion=result["reservationVersion"],
            occurredAt=current["now_at"].replace(tzinfo=timezone.utc).isoformat(),
            data=dict(
                result,
                reservationId=reservation_id,
                previousRoomId=old[0] if old else None,
                checkInDate=start,
                checkOutDate=end,
                operationKey=key,
            ),
        ),
    )


def replace_assignment(db, current, room, origin):
    prop, reservation_id = current["property_id"], current["reservation_id"]
    start, end = current["check_in_date"], current["check_out_date"]
    db.execute(
        """SELECT room_id FROM mock_assignment
        WHERE property_id=%s AND reservation_id=%s ORDER BY starts_on,segment_id""",
        (prop, reservation_id),
    )
    old = [row["room_id"] for row in db.fetchall()]
    if origin == "import" and room in old:
        raise OperationConflict("기존 배정 객실입니다")
    for target in sorted(set(old + [room])):
        db.execute(
            "SELECT grade FROM mock_room WHERE property_id=%s AND room_id=%s FOR UPDATE",
            (prop, target),
        )
        locked = db.fetchone()
        if target == room and (
            not locked or locked["grade"] != current["required_grade"]
        ):
            raise OperationConflict("객실 등급이 맞지 않습니다")
    db.execute(
        """SELECT 1 FROM mock_assignment a JOIN mock_reservation r USING(property_id,reservation_id)
        WHERE a.property_id=%s AND a.room_id=%s AND a.reservation_id<>%s AND r.status='confirmed'
        AND a.starts_on<%s AND a.ends_on>%s LIMIT 1""",
        (prop, room, reservation_id, end, start),
    )
    if db.fetchone():
        raise OperationConflict("기간 중 이미 배정된 객실입니다")
    db.execute(
        "DELETE FROM mock_assignment WHERE property_id=%s AND reservation_id=%s",
        (prop, reservation_id),
    )
    db.execute(
        """INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin)
         VALUES (%s,%s,%s,%s,%s,%s)""",
        (prop, reservation_id, room, start, end, origin),
    )
    db.execute(
        """UPDATE mock_reservation SET reservation_version=reservation_version+1,
          assignment_version=assignment_version+1, observed_at=UTC_TIMESTAMP(6)
          WHERE property_id=%s AND reservation_id=%s""",
        (prop, reservation_id),
    )
    return old


PMS_EVENTS = {
    "change-reservation": "ReservationChanged",
    "cancel-reservation": "ReservationCancelled",
    "change-assignment": "AssignmentChanged",
}


def change_reservation(runtime, action, details):
    prop, rid = details["propertyId"], details["reservationId"]
    expected = details["expectedReservationVersion"]
    fields = {"propertyId", "reservationId", "expectedReservationVersion"}
    if action == "change-assignment":
        fields.add("roomId")
    elif action == "change-reservation":
        fields.add("checkInAt")
    if (
        details.keys() != fields
        or type(expected) is not int
        or expected < 0
        or any(not isinstance(details[k], str) or not details[k].strip()
               for k in fields - {"expectedReservationVersion"})
        or prop not in runtime.properties
    ):
        raise ValueError
    with runtime.transaction() as db:
        db.execute(
            "SELECT * FROM mock_reservation WHERE property_id=%s AND reservation_id=%s FOR UPDATE",
            (prop, rid),
        )
        row = db.fetchone()
        if not row or row["status"] != "confirmed" or row["reservation_version"] != expected:
            raise ValueError
        data = dict(
            reservationId=rid,
            reservationVersion=expected + 1,
            checkInDate=row["check_in_date"].isoformat(),
            checkOutDate=row["check_out_date"].isoformat(),
        )
        if action == "change-assignment":
            room = details["roomId"]
            try:
                old = replace_assignment(db, row, room, "import")
            except OperationConflict as error:
                raise ValueError from error
            data.update(
                roomId=room,
                previousRoomId=old[0] if old else None,
                assignmentVersion=row["assignment_version"] + 1,
            )
        else:
            check_in = row["check_in_at"].replace(tzinfo=timezone.utc)
            if action == "change-reservation":
                updated = datetime.fromisoformat(details["checkInAt"])
                db.execute("SELECT time_zone FROM property WHERE property_id=%s", (prop,))
                zone = ZoneInfo(db.fetchone()["time_zone"])
                if (
                    updated.tzinfo is None
                    or updated == check_in
                    or updated.astimezone(zone).date() != row["check_in_date"]
                ):
                    raise ValueError
                check_in = updated.astimezone(timezone.utc)
            status = "cancelled" if action == "cancel-reservation" else "confirmed"
            db.execute(
                """UPDATE mock_reservation SET check_in_at=%s, status=%s,
                reservation_version=reservation_version+1, observed_at=UTC_TIMESTAMP(6)
                WHERE property_id=%s AND reservation_id=%s""",
                (check_in.replace(tzinfo=None), status, prop, rid),
            )
            data.update(status=status, checkInAt=check_in.isoformat())
        event_id = sha256(json.dumps(["pms", prop, rid, expected + 1]).encode()).hexdigest()
        enqueue(
            db,
            dict(
                producer="pms",
                eventType=PMS_EVENTS[action],
                eventId=event_id,
                sourceId=rid,
                sourceVersion=expected + 1,
                schemaVersion=1,
                propertyId=prop,
                occurredAt=runtime.clock.isoformat(),
                data=data,
            ),
        )
    return dict(eventId=event_id, sourceVersion=expected + 1)


def take_candidate(runtime, prop, grade, start, end):
    chaos = runtime.chaos
    if "candidate-taken" not in chaos.remaining:
        return
    with runtime.transaction() as db:
        db.execute(
            """SELECT q.room_id,r.reservation_id,r.reservation_version
            FROM room_proposal q JOIN change_case c USING(change_id)
            JOIN mock_room m ON m.property_id=c.property_id AND m.room_id=q.room_id
            JOIN mock_reservation r ON r.property_id=c.property_id
            WHERE c.property_id=%s AND q.status='pending' AND c.stage='review'
              AND m.grade=%s AND q.check_in_date=%s AND q.check_out_date=%s
              AND r.reservation_id<>c.reservation_id AND r.status='confirmed'
              AND r.required_grade=m.grade AND r.check_in_date<q.check_out_date
              AND r.check_out_date>q.check_in_date
            ORDER BY q.proposed_at,q.room_id,r.reservation_id LIMIT 1""",
            (prop, grade, start, end),
        )
        row = db.fetchone()
    if not row or not chaos.take("candidate-taken", [prop, row["room_id"]]):
        return
    try:
        result = change_reservation(runtime, "change-assignment", dict(
            propertyId=prop, reservationId=row["reservation_id"],
            roomId=row["room_id"], expectedReservationVersion=row["reservation_version"],
        ))
    except ValueError:
        chaos.emit(dict(kind="candidate-rejected"))
    else:
        chaos.emit(dict(kind="candidate-occupied", eventId=result["eventId"]))
