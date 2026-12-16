from datetime import timezone

from .paging import reservation_page


def notices(runtime, request):
    return reservation_page(
        runtime, request, "messaging", read_notices, require_version=True
    )


def read_notices(db, property_id, reservation, version):
    db.execute(
        """SELECT operation_key, room_id, status, retryable, notice_id, dispatched_at
                FROM mock_guest_notice
                WHERE property_id=%s AND reservation_id=%s AND assignment_version=%s
                ORDER BY operation_key""",
        (property_id, reservation, version),
    )
    items = []
    for row in db.fetchall():
        item = dict(
            operationKey=row["operation_key"],
            roomId=row["room_id"],
            status=row["status"],
        )
        if row["status"] == "succeeded":
            item.update(
                noticeId=row["notice_id"],
                dispatchedAt=row["dispatched_at"]
                .replace(tzinfo=timezone.utc)
                .isoformat(),
            )
        elif row["status"] == "failed":
            item["retryable"] = bool(row["retryable"])
        items.append(item)
    return items
