import json
from hashlib import sha256
from .assignment import lock_assignment
from .commands import WHERE, OperationConflict, succeed
from .outbox import enqueue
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


def send_notice(db, identity, reservation, body, *, failure=None):
    _, prop, key = identity
    rid, version, room = (
        body["reservationId"],
        body["assignmentVersion"],
        body["roomId"],
    )
    current = lock_assignment(db, prop, rid, room, version)
    db.execute(
        """SELECT operation_key,status,retryable FROM mock_guest_notice
        WHERE property_id=%s AND reservation_id=%s AND assignment_version=%s FOR UPDATE""",
        (prop, rid, version),
    )
    existing = db.fetchall()
    if existing:
        if (
            len(existing) != 1
            or existing[0]["operation_key"] != key
            or existing[0]["status"] != "failed"
            or not existing[0]["retryable"]
        ):
            raise OperationConflict("같은 배정에 이미 안내가 있습니다")
        db.execute(
            """UPDATE mock_guest_notice SET status='pending',retryable=NULL,source_version=source_version+1
            WHERE property_id=%s AND operation_key=%s""",
            (prop, key),
        )
    else:
        db.execute(
            """INSERT INTO mock_guest_notice
            (property_id,operation_key,reservation_id,assignment_version,room_id,notice_kind,status,source_version)
            VALUES (%s,%s,%s,%s,%s,%s,'pending',1)""",
            (prop, key, rid, version, room, body["noticeKind"]),
        )
    if failure is not None:
        reason, retryable = failure
        db.execute(
            """UPDATE mock_guest_notice SET status='failed',retryable=%s,source_version=source_version+1
            WHERE property_id=%s AND operation_key=%s""",
            (retryable, prop, key),
        )
        db.execute(
            """UPDATE mock_command_receipt SET status='failed',retryable=%s,result_json=%s,updated_at=UTC_TIMESTAMP(6)"""
            + WHERE,
            (retryable, json.dumps(dict(reasonCode=reason)), *identity),
        )
        return
    event_id = sha256(json.dumps(identity).encode()).hexdigest()
    notice = "notice-" + event_id
    db.execute(
        """UPDATE mock_guest_notice SET status='succeeded',notice_id=%s,dispatched_at=UTC_TIMESTAMP(6),source_version=source_version+1
        WHERE property_id=%s AND operation_key=%s""",
        (notice, prop, key),
    )
    db.execute(
        "SELECT source_version FROM mock_guest_notice WHERE property_id=%s AND operation_key=%s",
        (prop, key),
    )
    source_version = db.fetchone()["source_version"]
    succeed(db, identity, dict(noticeId=notice))
    now = current["now_at"].replace(tzinfo=timezone.utc).isoformat()
    enqueue(
        db,
        dict(
            eventId=event_id,
            eventType="GuestNoticeDispatched",
            schemaVersion=1,
            producer="messaging",
            propertyId=prop,
            sourceId=notice,
            sourceVersion=source_version,
            occurredAt=now,
            data=dict(
                noticeId=notice,
                reservationId=rid,
                assignmentVersion=version,
                roomId=room,
                operationKey=key,
                dispatchedAt=now,
            ),
        ),
    )
