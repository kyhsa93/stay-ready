from urllib.parse import parse_qs, urlsplit


def grants(runtime, request):
    try:
        args = parse_qs(
            urlsplit(request.path).query, keep_blank_values=True, strict_parsing=True
        )
        if args.keys() - {
            "reservationId",
            "assignmentVersion",
            "limit",
            "cursor",
        } or any(len(values) != 1 for values in args.values()):
            raise ValueError
        reservation = args["reservationId"][0]
        if not reservation.strip():
            raise ValueError
        version = args.get("assignmentVersion", [None])[0]
        if version is not None:
            if not version.isascii() or not version.isdecimal():
                raise ValueError
            version = int(version)
            if version > 2**63 - 1:
                raise ValueError
    except (KeyError, ValueError):
        return (
            400,
            dict(code="invalid-parameter", message="예약과 배정 버전을 확인하세요"),
            {},
        )

    def load():
        with runtime.transaction() as db:
            db.execute(
                """SELECT grant_id, room_id, assignment_version, revoked_at
                FROM mock_access_grant
                WHERE property_id=%s AND reservation_id=%s
                AND (%s IS NULL OR assignment_version=%s)
                ORDER BY grant_id""",
                (request.property_id, reservation, version, version),
            )
            items = [
                dict(
                    grantId=row["grant_id"],
                    roomId=row["room_id"],
                    assignmentVersion=row["assignment_version"],
                    status="active" if row["revoked_at"] is None else "revoked",
                )
                for row in db.fetchall()
            ]
        return dict(
            sourceVersion=None, observedAt=runtime.clock.isoformat(), items=items
        )

    return runtime.snapshots["access"].page(
        request.property_id,
        request.resource,
        dict(reservationId=reservation, assignmentVersion=version),
        load,
        limit=args.get("limit", [50])[0],
        cursor=args.get("cursor", [None])[0],
    )
