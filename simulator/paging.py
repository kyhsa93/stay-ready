from urllib.parse import parse_qs, urlsplit
import hmac
import json
import re
from collections import OrderedDict
from copy import deepcopy
from secrets import token_bytes, token_hex
from threading import Lock


class Snapshots:
    def __init__(self, capacity=256):
        if capacity < 1:
            raise ValueError("스냅샷 보관 한도는 양수여야 합니다")
        self.capacity = capacity
        self._key = token_bytes()
        self._lock = Lock()
        self._pages = OrderedDict()

    def expire(self, snapshot_id):
        with self._lock:
            self._pages.pop(snapshot_id, None)

    def _cursor(self, snapshot_id, offset, scope):
        payload = json.dumps([snapshot_id, offset, scope], sort_keys=True).encode()
        signature = hmac.digest(self._key, payload, "sha256").hex()
        return f"{snapshot_id}.{offset}.{signature}"

    def page(self, property_id, resource, filters, load, *, limit=50, cursor=None):
        invalid = (
            400,
            {"code": "invalid-parameter", "message": "페이지 인자를 확인하세요"},
            {},
        )
        if not re.fullmatch(r"[1-9][0-9]?|100", str(limit)):
            return invalid
        scope = (property_id, resource, filters)
        if cursor is None:
            snapshot_id = token_hex(16)
            offset = 0
            data = deepcopy(load())
            if len(data["items"]) > int(limit):
                with self._lock:
                    self._pages[snapshot_id] = data
                    if len(self._pages) > self.capacity:
                        self._pages.popitem(last=False)
        else:
            if not isinstance(cursor, str) or not re.fullmatch(
                r"[0-9a-f]{32}\.[1-9][0-9]{0,18}\.[0-9a-f]{64}", cursor
            ):
                return invalid
            snapshot_id, position, _ = cursor.split(".")
            offset = int(position)
            if not hmac.compare_digest(
                cursor, self._cursor(snapshot_id, offset, scope)
            ):
                return invalid
            with self._lock:
                data = self._pages.get(snapshot_id)
            if data is None:
                return (
                    409,
                    {
                        "code": "snapshot-expired",
                        "message": "첫 페이지부터 다시 조회하세요",
                    },
                    {},
                )
        end = offset + int(limit)
        next_cursor = (
            self._cursor(snapshot_id, end, scope) if end < len(data["items"]) else None
        )
        return (
            200,
            dict(
                data,
                snapshotId=snapshot_id,
                items=deepcopy(data["items"][offset:end]),
                nextCursor=next_cursor,
            ),
            {},
        )


def reservation_page(runtime, request, service, read, *, require_version):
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
        if require_version and version is None:
            raise ValueError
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
            items = read(db, request.property_id, reservation, version)
        return dict(
            sourceVersion=None, observedAt=runtime.clock.isoformat(), items=items
        )

    return runtime.snapshots[service].page(
        request.property_id,
        request.resource,
        dict(reservationId=reservation, assignmentVersion=version),
        load,
        limit=args.get("limit", [50])[0],
        cursor=args.get("cursor", [None])[0],
    )
