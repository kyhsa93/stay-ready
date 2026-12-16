import json
from datetime import timezone
from hashlib import sha256

from .commands import OperationConflict, succeed
from .outbox import enqueue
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


def revoke(db, identity, reservation, body):
    _, prop, key = identity
    grant = body["grantId"]
    db.execute(
        """SELECT reservation_id, assignment_version, room_id, revoked_at,
        source_version, UTC_TIMESTAMP(6) AS now_at FROM mock_access_grant
        WHERE property_id=%s AND grant_id=%s FOR UPDATE""",
        (prop, grant),
    )
    row = db.fetchone()
    if (
        not row
        or row["reservation_id"] != body["reservationId"]
        or row["room_id"] != body["roomId"]
        or row["assignment_version"] != body["assignmentVersion"]
        or row["revoked_at"] is not None
    ):
        raise OperationConflict("회수 가능한 권한이 아닙니다")
    db.execute(
        """UPDATE mock_access_grant SET revoke_key=%s, revoked_at=UTC_TIMESTAMP(6),
        source_version=source_version+1 WHERE property_id=%s AND grant_id=%s""",
        (key, prop, grant),
    )
    succeed(db, identity, dict(grantId=grant))
    enqueue(
        db,
        dict(
            eventId=sha256(json.dumps(identity).encode()).hexdigest(),
            eventType="AccessGrantRevoked",
            schemaVersion=1,
            producer="access",
            propertyId=prop,
            sourceId=grant,
            sourceVersion=row["source_version"] + 1,
            occurredAt=row["now_at"].replace(tzinfo=timezone.utc).isoformat(),
            data=dict(body, operationKey=key),
        ),
    )
