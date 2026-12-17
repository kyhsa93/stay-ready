import json
import re
from datetime import date, datetime, timezone
from urllib.parse import urlsplit

import pymysql

ROUTES = {
    (
        "pms",
        "assignment-changes",
    ): "expectedReservationVersion proposalId roomId checkInDate checkOutDate",
    ("access", "access-revocations"): "reservationId assignmentVersion roomId grantId",
    (
        "access",
        "access-grants",
    ): "reservationId assignmentVersion roomId checkInDate checkOutDate",
    ("messaging", "guest-notices"): "reservationId assignmentVersion roomId noticeKind",
    (
        "housekeeping",
        "housekeeping-alerts",
    ): "problemId reservationId roomId priority checkInAt",
}
WHERE = " WHERE service=%s AND property_id=%s AND operation_key=%s"


def unique(pairs):
    data = dict(pairs)
    if len(data) != len(pairs):
        raise ValueError
    return data


def read_body(request, fields):
    length = int(request.headers.get("Content-Length", "0"))
    if (
        not 0 < length <= 65536
        or request.headers.get_content_type() != "application/json"
    ):
        raise ValueError
    body = json.loads(request.rfile.read(length), object_pairs_hook=unique)
    if not isinstance(body, dict) or set(body) != set(fields.split()):
        raise ValueError
    for field, value in body.items():
        if field.endswith("Version"):
            if type(value) is not int or value < 0:
                raise ValueError
        elif not isinstance(value, str) or not value.strip():
            raise ValueError
        elif field.endswith("Date") and date.fromisoformat(value).isoformat() != value:
            raise ValueError
    if "checkInDate" in body and body["checkInDate"] >= body["checkOutDate"]:
        raise ValueError
    if "priority" in body and (
        body["priority"] not in ("watch", "urgent")
        or not re.fullmatch(
            r"[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-5][0-9]:[0-5][0-9]"
            r"(?:\.[0-9]+)?(?:[Zz]|[+-](?:[01][0-9]|2[0-3]):[0-5][0-9])",
            body["checkInAt"],
        )
        or datetime.fromisoformat(body["checkInAt"].upper()).utcoffset() is None
    ):
        raise ValueError
    return body


def status_body(row):
    data = json.loads(row["result_json"] or "{}")
    data.update(
        id=row["operation_key"],
        lastAttemptNo=row["last_attempt_no"],
        updatedAt=row["updated_at"].replace(tzinfo=timezone.utc).isoformat(),
        status=row["status"],
    )
    if row["status"] == "failed":
        data["retryable"] = bool(row["retryable"])
    return data


class OperationConflict(Exception):
    pass


def succeed(db, identity, result):
    db.execute(
        """UPDATE mock_command_receipt SET status='succeeded', retryable=NULL, result_json=%s,updated_at=UTC_TIMESTAMP(6)"""
        + WHERE,
        (json.dumps(result), *identity),
    )


def command(runtime, service, request):
    match = re.fullmatch(
        r"(?:reservations/([^/]+)/)?([^/]+)/([^/]{1,128})(?:/retry-attempts/([^/]+))?",
        request.resource,
    )
    if not match:
        return None
    reservation, kind, key, retry = match.groups()
    fields = ROUTES.get((service, kind))
    if not fields or bool(reservation) != (service == "pms"):
        return None
    identity = (service, request.property_id, key)
    body = None
    if retry is not None:
        if request.command != "PUT":
            return None
        if (
            not re.fullmatch(r"[1-9][0-9]{0,18}", retry)
            or request.headers.get("Content-Length", "0") != "0"
            or "Transfer-Encoding" in request.headers
        ):
            return (
                400,
                dict(
                    code="invalid-parameter", message="시도 번호와 빈 본문을 확인하세요"
                ),
                {},
            )
    elif request.command == "PUT":
        try:
            body = read_body(request, fields)
        except ValueError:
            return (
                400,
                dict(code="invalid-parameter", message="요청 본문을 확인하세요"),
                {},
            )
    for attempt in range(3):
        try:
            if retry is not None:
                return retry_command(
                    runtime, request, identity, reservation, kind, int(retry)
                )
            return accept(runtime, request, identity, reservation, kind, body)
        except OperationConflict as conflict:
            return 409, dict(code="operation-conflict", message=str(conflict)), {}
        except pymysql.OperationalError as exc:
            if exc.args[0] != 1213 or attempt == 2:
                raise


def accept(runtime, request, identity, reservation, kind, body):
    with runtime.transaction() as db:
        created = False
        if body is not None:
            db.execute(
                """INSERT INTO mock_command_receipt
                (service,property_id,operation_key,request_json,status,updated_at)
                VALUES (%s,%s,%s,%s,'pending',UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE operation_key=operation_key""",
                (*identity, json.dumps(dict(body, _resource=request.resource))),
            )
            created = db.rowcount == 1
        db.execute("SELECT * FROM mock_command_receipt" + WHERE, identity)
        row = db.fetchone()
        if not row:
            return None
        original = json.loads(row["request_json"])
        same_path = original.pop("_resource", request.resource) == request.resource
        if body is None and not same_path:
            return None
        if body is not None and (not same_path or original != body):
            return (
                409,
                dict(code="operation-conflict", message="같은 키의 요청이 다릅니다"),
                {},
            )
        if created:
            execute(runtime, db, identity, reservation, kind, body, 0)
            db.execute("SELECT * FROM mock_command_receipt" + WHERE, identity)
            row = db.fetchone()
        headers = {"Location": urlsplit(request.path).path} if created else {}
        return 201 if created else 200, status_body(row), headers


def execute(runtime, db, identity, reservation, kind, body, attempt):
    service, _, key = identity
    failure = runtime.command_failures.get((service, key, attempt))
    if failure is None and not attempt:
        if runtime.chaos.take("transient", kind):
            failure = True
        elif runtime.chaos.take("permanent", kind):
            failure = False
    control = runtime.controls.get(service)
    rollback = False
    if control:
        with control.lock:
            if key in control.rollback:
                control.rollback.remove(key)
                rollback = True
    if rollback and kind in runtime.effects:
        db.execute("SAVEPOINT before_effect")
        runtime.effects[kind](db, identity, reservation, body)
        db.execute("ROLLBACK TO SAVEPOINT before_effect")
        failure = True
    if failure is not None:
        reason = "temporary-failure" if failure else "permanent-failure"
        db.execute(
            """UPDATE mock_command_receipt SET status='failed',retryable=%s,
            result_json=%s,updated_at=UTC_TIMESTAMP(6)""" + WHERE,
            (failure, json.dumps(dict(reasonCode=reason)), *identity),
        )
    elif kind in runtime.effects:
        runtime.effects[kind](db, identity, reservation, body)


def retry_command(runtime, request, identity, reservation, kind, attempt):
    with runtime.transaction() as db:
        db.execute(
            "SELECT * FROM mock_command_receipt" + WHERE + " FOR UPDATE", identity
        )
        row = db.fetchone()
        if not row:
            return None
        original = json.loads(row["request_json"])
        path = request.resource.rsplit("/", 2)[0]
        if original.pop("_resource", path) != path or set(original) != set(
            ROUTES[identity[0], kind].split()
        ):
            return None
        if attempt <= row["last_attempt_no"]:
            return 200, status_body(row), {}
        if (
            attempt != row["last_attempt_no"] + 1
            or row["status"] != "failed"
            or not row["retryable"]
        ):
            raise OperationConflict("일시 실패의 다음 시도만 허용합니다")
        db.execute(
            "SELECT status FROM mock_reservation WHERE property_id=%s AND reservation_id=%s FOR UPDATE",
            (identity[1], reservation or original["reservationId"]),
        )
        target = db.fetchone()
        if not target or target["status"] != "confirmed":
            raise OperationConflict("예약이 유효하지 않습니다")
        db.execute(
            """UPDATE mock_command_receipt SET status='pending',retryable=NULL,result_json=NULL,
            last_attempt_no=%s,updated_at=UTC_TIMESTAMP(6)"""
            + WHERE,
            (attempt, *identity),
        )
        execute(runtime, db, identity, reservation, kind, original, attempt)
        db.execute("SELECT * FROM mock_command_receipt" + WHERE, identity)
        return 201, status_body(db.fetchone()), {}
