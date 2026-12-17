import json
from collections import deque
from threading import Event, Lock
from urllib.parse import parse_qs, urlsplit

from .commands import unique
from .generator_state import generator_state
from .outbox import enqueue
from .pms import PMS_EVENTS, change_reservation


def invalid():
    return 400, dict(code="invalid-parameter", message="제어 요청을 확인하세요"), {}


class Control:
    def __init__(self, service):
        self.service = service
        self.lock = Lock()
        self.calls = deque(maxlen=10000)
        self.errors = {}
        self.drop = set()
        self.rollback = set()
        self.scan = None
        self.failed = Event()
        self.scan_gate = Event()
        self.scan_gate.set()
        self.hold = None
        self.waiting = {}

    def close(self):
        self.scan_gate.set()
        with self.lock:
            for gate in self.waiting.values():
                gate.set()

    def handle(self, runtime, request):
        try:
            size = int(request.headers.get("Content-Length", "0"))
            if (
                not 0 < size <= 65536
                or request.headers.get_content_type() != "application/json"
            ):
                return invalid()
            payload = json.loads(request.rfile.read(size), object_pairs_hook=unique)
            if payload["service"] != self.service or not isinstance(
                payload["details"], dict
            ):
                return invalid()
            action = payload["action"]
            details = payload["details"]
            if (
                action == "await-grant-continuation-failure"
                and self.service == "access"
            ):
                if not self.failed.wait(15):
                    return (
                        408,
                        dict(code="timeout", message="후속 페이지 오류가 없습니다"),
                        {},
                    )
                return 200, {}, {}
            if self.service == "housekeeping" and action == "set-room-condition":
                return 200, self.condition(runtime, details), {}
            if self.service == "pms" and action == "generator-state" and not details:
                return 200, generator_state(runtime), {}
            if self.service == "pms" and action in PMS_EVENTS:
                return 200, change_reservation(runtime, action, details), {}
            with self.lock:
                result = self.apply(runtime, action, details)
            return 200, {} if result is None else result, {}
        except (KeyError, TypeError, ValueError, OverflowError):
            return invalid()

    def condition(self, runtime, d):
        prop, room = d["propertyId"], d["roomId"]
        if prop not in runtime.properties or not isinstance(room, str):
            raise ValueError
        fields = {name: d[name] for name in ("cleaned", "inspected", "outOfService")}
        if any(type(v) != bool for v in fields.values()):
            raise ValueError
        guard = ""
        args = (*fields.values(), prop, room)
        if "expectedSourceVersion" in d:
            expected = d["expectedSourceVersion"]
            if type(expected) != int or not 0 <= expected < 2**63:
                raise ValueError
            guard = """ AND source_version=%s AND
                (cleaned<>%s OR inspected<>%s OR out_of_service<>%s)"""
            args += (expected, *fields.values())
        with runtime.transaction() as db:
            db.execute(
                """UPDATE mock_room_condition SET cleaned=%s,inspected=%s,out_of_service=%s,
                source_version=source_version+1, observed_at=UTC_TIMESTAMP(6)
                WHERE property_id=%s AND room_id=%s""" + guard,
                args,
            )
            if not db.rowcount:
                raise ValueError
            db.execute(
                "SELECT source_version FROM mock_room_condition WHERE property_id=%s AND room_id=%s",
                (prop, room),
            )
            version = db.fetchone()["source_version"]
            event_id = f"condition-{runtime.random[self.service].getrandbits(128):032x}"
            enqueue(
                db,
                dict(
                    producer=self.service,
                    eventType="RoomConditionChanged",
                    eventId=event_id,
                    sourceId=room,
                    sourceVersion=version,
                    schemaVersion=1,
                    propertyId=prop,
                    occurredAt=runtime.clock.isoformat(),
                    data=dict(fields, roomId=room),
                ),
            )
        return dict(eventId=event_id, sourceVersion=version)

    def apply(self, runtime, action, d):
        service = self.service
        if action == "expire-snapshot":
            runtime.snapshots[service].expire(d["snapshotId"])
        elif action == "advance-clock":
            if type(d["seconds"]) != int or d["seconds"] < 0:
                raise ValueError
            runtime.delivery.advance(service, d["seconds"])
        elif action == "resume-delivery":
            runtime.delivery.resume(service, d["eventId"])
        elif action == "fail-command-execution":
            if (
                type(d["retryable"]) != bool
                or type(d["attemptNo"]) != int
                or d["attemptNo"] < 0
            ):
                raise ValueError
            runtime.command_failures[service, d["operationKey"], d["attemptNo"]] = d[
                "retryable"
            ]
        elif action == "rollback-next-effect":
            self.rollback.add(d["operationKey"])
        elif action == "fail-next":
            if type(d["status"]) != int or not 400 <= d["status"] < 600:
                raise ValueError
            self.errors[d["method"], d["path"]] = d["status"]
        elif action == "drop-response-after-commit":
            self.drop.add((d["method"], d["path"]))
        elif action == "received-requests":
            return [
                r for r in self.calls if r["path"].startswith(d.get("pathPrefix", ""))
            ]
        elif service != "access":
            raise ValueError
        elif action == "fail-grant-continuation" and d["status"] in (409, 503):
            self.scan = d
            self.failed.clear()
        elif action == "release-grant-scan":
            self.scan_gate.set()
        elif action == "grant-list-request-log":
            return [
                r for r in self.calls if r.get("reservationId") == d["reservationId"]
            ]
        elif (
            action == "hold-command-response"
            and d["kind"] == "access-grant"
            and d["outcome"] in ("pending", "timeout")
        ):
            self.hold = d["outcome"]
        elif action == "release-command-response":
            self.waiting.pop(d["operationKey"]).set()
        else:
            raise ValueError

    def dispatch(self, runtime, request):
        url = urlsplit(request.path)
        path = request.command, url.path
        grant = (
            self.service == "access"
            and request.resource == "grants"
            and request.command == "GET"
        )
        query = parse_qs(url.query)
        cursor = query.get("cursor", [None])[0]
        if grant and not self.scan_gate.wait(15):
            return 503, dict(code="source-unavailable", message="조회 보류 중"), {}
        key = request.resource.split("/")[-1]
        gate = None
        with self.lock:
            status = self.errors.pop(path, None)
            if grant and cursor and self.scan:
                status = self.scan["status"]
                if self.scan.get("holdRetry"):
                    self.scan_gate.clear()
                self.scan = None
                if status == 409:
                    runtime.snapshots["access"].expire(cursor.split(".")[0])
                self.failed.set()
            if (
                self.hold
                and request.command == "PUT"
                and request.resource.startswith("access-grants/")
                and not status
            ):
                outcome, self.hold = self.hold, None
                gate = self.waiting[key] = Event()
        if status:
            data = dict(
                code="snapshot-expired" if status == 409 else "source-unavailable",
                message="주입한 모의 장애",
            )
            headers = {}
        else:
            status, data, headers = request.server.dispatch(
                runtime, self.service, request
            )
        with self.lock:
            record = dict(method=path[0], path=path[1], status=status)
            if grant:
                record.update(
                    reservationId=query.get("reservationId", [None])[0],
                    cursor=cursor,
                    snapshotId=data.get("snapshotId"),
                    nextCursor=data.get("nextCursor"),
                    grantIds=[item["grantId"] for item in data.get("items", [])],
                )
            self.calls.append(record)
            if path in self.drop and status < 300:
                self.drop.remove(path)
                request.drop = True
        if (
            self.service == "messaging" and status == 201 and data.get("status") == "succeeded"
            and runtime.chaos.take("response-loss", data["id"])
        ):
            request.drop = True
        if gate:
            released = gate.wait(15)
            with self.lock:
                self.waiting.pop(key, None)
            if not released or outcome == "timeout":
                request.drop = True
            elif status == 201:
                data = dict(
                    id=key,
                    lastAttemptNo=data["lastAttemptNo"],
                    updatedAt=data["updatedAt"],
                    status="pending",
                )
        return status, data, headers
