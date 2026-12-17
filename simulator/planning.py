"""도착 순서와 독립적인 모의 원본 복사본 위에서 사건을 계획한다."""

from datetime import datetime, timedelta



ACTIONS = ("change-reservation", "cancel-reservation", "change-assignment", "set-room-condition")


def local_time(row):
    return datetime.fromisoformat(row["checkInAt"])


def period(row):
    return [local_time(row).date().isoformat(), row["checkOutDate"]]


def choices(state):
    bookings = sorted(
        (b for b in state["reservations"] if b["status"] == "confirmed"),
        key=lambda b: (b["propertyId"], b["reservationId"]),
    )
    rooms = sorted(state["rooms"], key=lambda r: (r["propertyId"], r["roomId"]))
    groups = {}
    for room in rooms:
        if not room["outOfService"]:
            groups.setdefault((room["propertyId"], room["grade"]), []).append(room)
    available = {}
    moves = []
    for booking in bookings:
        if not booking["roomId"]:
            continue
        start, end = period(booking)
        key = booking["propertyId"], booking["requiredRoomGrade"]
        group = (*key, start, end)
        if group not in available:
            available[group] = [
                r for r in groups.get(key, ())
                if not any(a < end and start < b for a, b in r["occupied"])
            ]
        targets = available[group]
        if any(r["roomId"] != booking["roomId"] for r in targets):
            moves.append((booking, targets))
    return bookings, bookings, moves, rooms


def plan(state, weights, rng):
    pools = choices(state)
    effective = [weight if pool else 0 for weight, pool in zip(weights, pools)]
    if not sum(effective):
        return None
    index = rng.choices(range(4), weights=effective)[0]
    action = ACTIONS[index]
    row = rng.choice(pools[index])
    if index == 3:
        details = dict(propertyId=row["propertyId"], roomId=row["roomId"],
                       expectedSourceVersion=row["sourceVersion"], cleaned=row["cleaned"],
                       inspected=row["inspected"], outOfService=not row["outOfService"])
        row["sourceVersion"] += 1
        row["outOfService"] = details["outOfService"]
        return "housekeeping", action, details
    if index == 2:
        row, targets = row
    details = dict(propertyId=row["propertyId"], reservationId=row["reservationId"],
                   expectedReservationVersion=row["reservationVersion"])
    row["reservationVersion"] += 1
    if index == 0:
        current = local_time(row)
        updated = current + timedelta(minutes=30 if current.hour < 23 else -30)
        details["checkInAt"] = row["checkInAt"] = updated.isoformat()
    else:
        dates = period(row)
        for room in state["rooms"]:
            if room["propertyId"] == row["propertyId"] and room["roomId"] == row["roomId"]:
                if dates in room["occupied"]:
                    room["occupied"].remove(dates)
                break
        if index == 1:
            row["status"] = "cancelled"
        else:
            target = rng.choice([r for r in targets if r["roomId"] != row["roomId"]])
            target["occupied"].append(dates)
            details["roomId"] = row["roomId"] = target["roomId"]
    return "pms", action, details
