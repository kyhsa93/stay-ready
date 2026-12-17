from datetime import timezone
from zoneinfo import ZoneInfo


def generator_state(runtime):
    props = tuple(sorted(runtime.properties))
    if not props:
        raise ValueError
    with runtime.transaction() as db:
        db.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY")
        db.execute(
            """SELECT r.property_id,r.reservation_id,r.status,r.reservation_version,
            r.check_in_at,r.check_out_date,r.required_grade,p.time_zone,a.room_id,
            a.starts_on,a.ends_on FROM mock_reservation r JOIN property p USING(property_id)
            LEFT JOIN mock_assignment a USING(property_id,reservation_id)
            WHERE r.property_id IN %s ORDER BY r.property_id,r.reservation_id,a.starts_on,a.segment_id""",
            (props,),
        )
        reservations = {}
        occupied = {}
        for row in db.fetchall():
            prop, rid, room = row["property_id"], row["reservation_id"], row["room_id"]
            if room and row["status"] == "confirmed":
                occupied.setdefault((prop, room), []).append(
                    [row["starts_on"].isoformat(), row["ends_on"].isoformat()]
                )
            if (prop, rid) in reservations:
                reservations[prop, rid]["roomId"] = None
                continue
            local = row["check_in_at"].replace(tzinfo=timezone.utc).astimezone(ZoneInfo(row["time_zone"]))
            reservations[prop, rid] = dict(
                propertyId=prop, reservationId=rid, status=row["status"],
                reservationVersion=row["reservation_version"], checkInAt=local.isoformat(),
                checkOutDate=row["check_out_date"].isoformat(), roomId=room,
                requiredRoomGrade=row["required_grade"],
            )
        db.execute(
            """SELECT property_id,room_id,grade,source_version,cleaned,inspected,out_of_service
            FROM mock_room JOIN mock_room_condition USING(property_id,room_id)
            WHERE property_id IN %s ORDER BY property_id,room_id""",
            (props,),
        )
        rooms = [
            dict(
                propertyId=row["property_id"], roomId=row["room_id"], grade=row["grade"],
                sourceVersion=row["source_version"], cleaned=bool(row["cleaned"]),
                inspected=bool(row["inspected"]), outOfService=bool(row["out_of_service"]),
                occupied=occupied.get((row["property_id"], row["room_id"]), []),
            )
            for row in db.fetchall()
        ]
        db.execute(
            """SELECT COUNT(*) AS pending,COUNT(CASE WHEN delivery_attempts>0 THEN 1 END) AS failed
            FROM event_outbox WHERE delivered_at IS NULL AND property_id IN %s""",
            (props,),
        )
        return dict(**db.fetchone(), reservations=list(reservations.values()), rooms=rooms)
