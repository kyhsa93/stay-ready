from .assignment import lock_assignment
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


def prepare(db, identity, reservation, body):
    _, prop, key = identity
    rid, version, room = (
        body["reservationId"],
        body["assignmentVersion"],
        body["roomId"],
    )
    current = lock_assignment(db, prop, rid, room, version)
    if (
        current["check_in_date"].isoformat() != body["checkInDate"]
        or current["check_out_date"].isoformat() != body["checkOutDate"]
    ):
        raise OperationConflict("숙박 기간이 다릅니다")
    db.execute(
        """SELECT 1 FROM mock_access_grant WHERE property_id=%s
        AND reservation_id=%s AND assignment_version=%s AND revoked_at IS NULL LIMIT 1 FOR UPDATE""",
        (prop, rid, version),
    )
    if db.fetchone():
        raise OperationConflict("해당 배정의 권한이 이미 발급되었습니다")
    event_id = sha256(json.dumps(identity).encode()).hexdigest()
    grant = "grant-" + event_id
    db.execute(
        """INSERT INTO mock_access_grant
        (property_id,grant_id,reservation_id,assignment_version,room_id,prepare_key,prepared_at,source_version)
        VALUES (%s,%s,%s,%s,%s,%s,UTC_TIMESTAMP(6),1)""",
        (prop, grant, rid, version, room, key),
    )
    succeed(db, identity, dict(grantId=grant))
    enqueue(
        db,
        dict(
            eventId=event_id,
            eventType="AccessGrantPrepared",
            schemaVersion=1,
            producer="access",
            propertyId=prop,
            sourceId=grant,
            sourceVersion=1,
            occurredAt=current["now_at"].replace(tzinfo=timezone.utc).isoformat(),
            data=dict(
                reservationId=rid,
                assignmentVersion=version,
                grantId=grant,
                roomId=room,
                operationKey=key,
            ),
        ),
    )
