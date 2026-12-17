"""SC-06·39·40·46 모의 PMS 원본·발신 경계 검사. 구독자 검사는 e2e/test_webhooks.py 참고."""

import json
from concurrent.futures import ThreadPoolExecutor
from contextlib import nullcontext
from datetime import datetime
from unittest.mock import Mock

import pymysql
import pytest

from simulator.runtime import Runtime, running
from simulator.seed import initialize
from tests.e2e.conftest import env, mysql_server

TIME = "2026-12-16T16:30:00+09:00"
CASES = [
    ("change-reservation", {"checkInAt": TIME}, "ReservationChanged"),
    ("cancel-reservation", {}, "ReservationCancelled"),
    ("change-assignment", {"roomId": "1205"}, "AssignmentChanged"),
]
TABLES = (
    "mock_reservation", "mock_assignment", "event_outbox",
    "mock_access_grant", "mock_guest_notice", "mock_room_condition",
)


@pytest.fixture
def delivery(env, monkeypatch):
    config = dict(env.variables, MYSQL_HOST="127.0.0.1", SIM_ROOM_COUNT="4",
                  SIM_RESERVATION_COUNT="3", E2E_CONTROL_ENABLED="1")
    assert initialize(config)
    runtime = Runtime(config)
    monkeypatch.setattr(runtime.delivery, "running", nullcontext)
    monkeypatch.setattr(runtime.delivery, "send", Mock(side_effect=[(503, ""), (202, "")]))
    with running(runtime):
        yield runtime.delivery


def change(env, action, fields, version=12):
    details = dict(propertyId="p1", reservationId="A", expectedReservationVersion=version)
    return env.request("pms", "POST", "/__control", actor="worker",
                       json=dict(service="pms", action=action, details={**details, **fields}))


@pytest.mark.parametrize("action,fields,kind", CASES)
def test_commit_readback_retry(env, delivery, action, fields, kind):
    response = change(env, action, fields)
    assert response.status_code == 200, response.text
    (row,) = env.sql("SELECT envelope_json FROM event_outbox")
    event = json.loads(row["envelope_json"])
    assert event["eventId"] == response.json()["eventId"]
    assert event["sourceVersion"] == response.json()["sourceVersion"] == 13
    assert (event["producer"], event["propertyId"], event["sourceId"]) == ("pms", "p1", "A")
    assert event["eventType"] == kind
    source = env.request("pms", "GET", "/api/v1/properties/p1/reservations/A", actor="worker").json()
    assert source["reservationVersion"] == source["sourceVersion"] == 13
    assert source["assignmentVersion"] == (8 if "roomId" in fields else 7)
    assert source["status"] == ("cancelled" if kind == "ReservationCancelled" else "confirmed")
    if "checkInAt" in fields:
        assert datetime.fromisoformat(source["checkInAt"]) == datetime.fromisoformat(TIME)
    if "roomId" in fields:
        assert [a["roomId"] for a in source["assignments"]] == ["1205"]
        assert "operationKey" not in event["data"]
    before = env.snapshot(*TABLES)
    stale = change(env, action, fields)
    assert stale.status_code == 400 and stale.json()["code"] == "invalid-parameter"
    if kind == "ReservationCancelled":
        for other, values, _ in CASES:
            assert change(env, other, values, 13).status_code == 400
    assert before == env.snapshot(*TABLES)
    assert delivery.once("pms")
    delivery.advance("pms", 10)
    assert delivery.once("pms")
    assert not delivery.once("pms")
    assert [(c.args[0], json.loads(c.args[1])) for c in delivery.send.call_args_list] == [
        ("pms", event), ("pms", event)
    ]


@pytest.mark.parametrize("action,fields,kind", CASES)
def test_rollback_after_enqueue(env, delivery, monkeypatch, action, fields, kind):
    before = env.snapshot(*TABLES)
    execute = pymysql.cursors.Cursor.execute
    injected = []

    def fail_after_write(cursor, query, args=None):
        result = execute(cursor, query, args)
        if "insert" in query.lower() and "event_outbox" in query.lower():
            injected.append(kind)
            raise pymysql.OperationalError(1213, "모의 저장 실패")
        return result

    monkeypatch.setattr(pymysql.cursors.Cursor, "execute", fail_after_write)
    response = change(env, action, fields)
    assert injected == [kind], response.text
    assert response.status_code == 503
    assert before == env.snapshot(*TABLES)
    assert not delivery.once("pms")
    delivery.send.assert_not_called()


def test_one_writer_per_version(env, delivery):
    with ThreadPoolExecutor(2) as pool:
        jobs = [pool.submit(change, env, action, fields) for action, fields, _ in CASES[:2]]
    assert sorted(job.result().status_code for job in jobs) == [200, 400]
    assert len(env.sql("SELECT * FROM event_outbox")) == 1
