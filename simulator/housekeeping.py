from datetime import timezone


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
