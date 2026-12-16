import json
import logging
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection, HTTPException
from threading import Event, Lock, Thread
from urllib.parse import urlsplit

import pymysql

EVENTS = {
    "pms": {"ReservationChanged", "ReservationCancelled", "AssignmentChanged"},
    "housekeeping": {"RoomConditionChanged"},
    "access": {"AccessGrantPrepared", "AccessGrantRevoked"},
    "messaging": {"GuestNoticeDispatched"},
}


def enqueue(db, envelope):
    if envelope["eventType"] not in EVENTS[envelope["producer"]]:
        raise ValueError("발신자와 이벤트가 일치하지 않습니다")
    db.execute(
        """INSERT INTO event_outbox
        (producer,event_id,property_id,event_type,envelope_json,created_at,next_attempt_at)
        VALUES (%s,%s,%s,%s,%s,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))""",
        (
            envelope["producer"],
            envelope["eventId"],
            envelope["propertyId"],
            envelope["eventType"],
            json.dumps(envelope, allow_nan=False),
        ),
    )


class Delivery:
    def __init__(self, runtime):
        self.runtime = runtime
        self.url = urlsplit(runtime.urls["app"])
        if (
            self.url.scheme != "http"
            or self.url.hostname != "127.0.0.1"
            or not self.url.port
        ):
            raise ValueError("웹훅은 로컬 모의 서버만 허용합니다")
        self.lock = Lock()
        self.offset = {service: timedelta() for service in EVENTS}

    def advance(self, service, seconds):
        with self.lock:
            self.offset[service] += timedelta(seconds=seconds)

    def send(self, service, body):
        conn = HTTPConnection(self.url.hostname, self.url.port, timeout=2)
        try:
            conn.request(
                "POST",
                f"/api/v1/webhooks/{service}",
                body.encode(),
                {
                    "Content-Type": "application/json",
                    "Authorization": "Bearer " + self.runtime.tokens[service],
                },
            )
            response = conn.getresponse()
            return response.status, response.getheader("Retry-After", "")
        except (OSError, HTTPException):
            return None, ""
        finally:
            conn.close()

    def once(self, service):
        with self.lock:
            now = (
                (self.runtime.clock + self.offset[service])
                .astimezone(timezone.utc)
                .replace(tzinfo=None)
            )
            with self.runtime.transaction() as db:
                db.execute(
                    """SELECT event_id,envelope_json,delivery_attempts FROM event_outbox
                    WHERE producer=%s AND delivered_at IS NULL AND next_attempt_at<=%s
                    ORDER BY next_attempt_at,event_id LIMIT 1""",
                    (service, now),
                )
                row = db.fetchone()
            if not row:
                return False
            status, retry = self.send(service, row["envelope_json"])
            attempts = row["delivery_attempts"]
            seconds = (10, 30, 60)[min(attempts, 2)]
            if status == 429 and retry.isdigit() and len(retry) <= 9:
                seconds = max(1, int(retry))
            due = now + timedelta(seconds=seconds)
            if status is not None and status not in (202, 429) and status < 500:
                due = datetime.max
            with self.runtime.transaction() as db:
                db.execute(
                    """UPDATE event_outbox SET delivery_attempts=delivery_attempts+1,
                    delivered_at=%s,next_attempt_at=%s
                    WHERE producer=%s AND event_id=%s AND delivered_at IS NULL AND delivery_attempts=%s""",
                    (
                        now if status == 202 else None,
                        due,
                        service,
                        row["event_id"],
                        attempts,
                    ),
                )
            return True

    def resume(self, service, event_id):
        with self.runtime.transaction() as db:
            db.execute(
                """UPDATE event_outbox SET next_attempt_at=UTC_TIMESTAMP(6)
            WHERE producer=%s AND event_id=%s AND delivered_at IS NULL AND next_attempt_at=%s""",
                (service, event_id, datetime.max),
            )

    @contextmanager
    def running(self):
        stop = Event()

        def poll():
            while not stop.wait(0.2):
                for service in EVENTS:
                    if stop.is_set():
                        return
                    try:
                        self.once(service)
                    except pymysql.MySQLError:
                        logging.warning("발송 상태 확인 실패, 다음 주기에 재개합니다")

        thread = Thread(target=poll)
        thread.start()
        try:
            yield
        finally:
            stop.set()
            thread.join()
