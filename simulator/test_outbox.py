import json
from http.server import BaseHTTPRequestHandler, HTTPServer
from threading import Thread
from urllib.parse import urlsplit

import pytest

from simulator.runtime import Runtime
from simulator.outbox import enqueue


def test_committed_event_delivery(env):
    runtime = Runtime(env.variables)
    service = "housekeeping"
    delivery = runtime.delivery
    event = dict(
        producer=service,
        propertyId="p1",
        eventId="e1",
        eventType="RoomConditionChanged",
        sourceId="1203",
        sourceVersion=1,
        occurredAt=runtime.clock.isoformat(),
        schemaVersion=1,
        data=dict(roomId="1203", cleaned=True, inspected=True, outOfService=True),
    )
    insert = "INSERT INTO mock_room VALUES ('p1','1203','1203','standard')"
    with pytest.raises(RuntimeError):
        with runtime.transaction() as db:
            db.execute(insert)
            enqueue(db, event)
            raise RuntimeError
    assert not delivery.once(service)
    assert not delivery.has_work()
    assert not env.sql("SELECT * FROM mock_room")
    with runtime.transaction() as db:
        db.execute(insert)
        enqueue(db, event)
        assert not delivery.once(service)
    assert delivery.has_work()
    assert env.sql("SELECT * FROM mock_room")
    calls = []
    responses = iter([429, 503, None, 403, 202])

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            calls.append(
                (
                    self.path,
                    self.headers["Authorization"],
                    json.loads(self.rfile.read(int(self.headers["Content-Length"]))),
                )
            )
            status = next(responses)
            if status:
                self.send_response(status)
                if status == 429:
                    self.send_header("Retry-After", "17")
                self.end_headers()

    with HTTPServer(("127.0.0.1", urlsplit(env.urls["app"]).port), Handler) as server:
        thread = Thread(target=server.serve_forever)
        thread.start()
        try:
            for delay in [17, 30, 60, 120]:
                assert delivery.once(service)
                assert not delivery.has_work()
                delivery.advance(service, delay - 1)
                assert not delivery.once(service)
                delivery.advance(service, 1)
                assert delivery.has_work() == (delay != 120)
            assert not delivery.once(service)
            delivery.resume(service, "e1")
            assert delivery.has_work()
            assert delivery.once(service)
            assert not delivery.once(service)
        finally:
            server.shutdown()
            thread.join()
    assert (
        calls
        == [("/api/v1/webhooks/housekeeping", "Bearer " + env.tokens[service], event)]
        * 5
    )
    assert env.sql(
        "SELECT delivery_attempts FROM event_outbox WHERE delivered_at IS NOT NULL"
    ) == [{"delivery_attempts": 5}]
