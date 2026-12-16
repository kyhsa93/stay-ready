from .paging import reservation_page


def grants(runtime, request):
    return reservation_page(
        runtime, request, "access", read_grants, require_version=False
    )


def read_grants(db, property_id, reservation, version):
    db.execute(
        """SELECT grant_id, room_id, assignment_version, revoked_at
        FROM mock_access_grant
        WHERE property_id=%s AND reservation_id=%s
        AND (%s IS NULL OR assignment_version=%s)
        ORDER BY grant_id""",
        (property_id, reservation, version, version),
    )
    return [
        dict(
            grantId=row["grant_id"],
            roomId=row["room_id"],
            assignmentVersion=row["assignment_version"],
            status="active" if row["revoked_at"] is None else "revoked",
        )
        for row in db.fetchall()
    ]
