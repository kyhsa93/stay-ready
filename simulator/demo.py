"""시드 상태에서만 예약 A의 객실 고장을 한 번 발생시킨다."""


def start_demo(control):
    snapshot = control("pms", "generator-state", {})
    initial = any(
        row["propertyId"] == "p1" and row["reservationId"] == "A"
        and row["status"] == "confirmed" and row["roomId"] == "1203"
        for row in snapshot["reservations"]
    )
    if initial:
        for room in snapshot["rooms"]:
            if (room["propertyId"] == "p1" and room["roomId"] == "1203"
                    and room["sourceVersion"] == 1 and not room["outOfService"]):
                return control("housekeeping", "set-room-condition", dict(
                    propertyId="p1", roomId="1203", expectedSourceVersion=1,
                    cleaned=room["cleaned"], inspected=room["inspected"], outOfService=True,
                ))["eventId"]
    return None
