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
            items = [
                dict(
                    id=row["reservation_id"],
                    status=row["status"],
                    reservationVersion=row["reservation_version"],
                    checkInAt=row["check_in_at"]
                    .replace(tzinfo=timezone.utc)
                    .isoformat(),
                    checkOutDate=row["check_out_date"].isoformat(),
                    requiredRoomGrade=row["required_grade"],
                )
                for row in db.fetchall()
            ]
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
