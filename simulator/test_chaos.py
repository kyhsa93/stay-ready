import pytest
import requests

from simulator.chaos import Chaos
from simulator.runtime import Runtime, running
from tests.e2e.test_operator import arrival, proposal
from tests.e2e.test_services import COMMANDS, READS, P, seed


def setup(env, fault):
    runtime = Runtime(dict(env.variables, E2E_CONTROL_ENABLED="1"))
    runtime.chaos = Chaos(dict(SIM_MODE="chaos", CHAOS_FAULTS=fault))
    return runtime, {"Authorization": "Bearer " + env.tokens["worker"]}


@pytest.mark.parametrize("fault", ["response-loss", "transient", "permanent"])
def test_notice_fault(env, fault):
    runtime, headers = setup(env, fault)
    seed(env, 8)
    service, path, body, _ = COMMANDS[4]
    url = env.urls[service] + P + path
    with running(runtime):
        if fault == "response-loss":
            with pytest.raises(requests.ConnectionError):
                requests.put(url, json=body, headers=headers, timeout=4)
            assert requests.get(url, headers=headers, timeout=4).json()["status"] == "succeeded"
            assert requests.put(url, json=body, headers=headers, timeout=4).status_code == 200
        else:
            initial = requests.put(url, json=body, headers=headers, timeout=4).json()
            assert initial["status"] == "failed"
            assert initial["retryable"] == (fault == "transient")
            retry = requests.put(url + "/retry-attempts/1", headers=headers, timeout=4)
            assert retry.status_code == (201 if fault == "transient" else 409)
        assert len(env.sql("SELECT * FROM mock_guest_notice")) == int(fault != "permanent")


def test_candidate_race(env):
    runtime, headers = setup(env, "candidate-taken")
    seed(env)
    arrival(env)
    proposal(env)
    env.sql("""INSERT INTO mock_reservation SELECT property_id,'B',reservation_version,
        assignment_version,status,required_grade,check_in_at,check_in_date,check_out_date,
        observed_at FROM mock_reservation WHERE reservation_id='A'""")
    service, path, params, _ = READS[2]
    with running(runtime):
        response = requests.get(env.urls[service] + P + path, params=params, headers=headers, timeout=5)
        assert not response.json()["items"]
        assert env.sql("SELECT room_id FROM mock_assignment WHERE reservation_id='B'") == [dict(room_id="1205")]
        service, path, body, _ = COMMANDS[1]
        assert requests.put(env.urls[service] + P + path, json=body, headers=headers, timeout=4).status_code == 409


def test_duplicate_and_reversed_committed_webhooks(env):
    import json
    from http.server import BaseHTTPRequestHandler, HTTPServer
    from threading import Thread
    from urllib.parse import urlsplit
    from simulator.pms import change_reservation

    seed(env)
    runtime = Runtime(env.variables)
    runtime.chaos = Chaos(dict(SIM_MODE="chaos", CHAOS_FAULTS="reverse",
                               WEBHOOK_DUPLICATE_PROBABILITY="1", WEBHOOK_DELAY_PROBABILITY="0"))
    calls = []

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            calls.append(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
            self.send_response(202)
            self.end_headers()

    with HTTPServer(("127.0.0.1", urlsplit(env.urls["app"]).port), Handler) as server:
        thread = Thread(target=server.serve_forever)
        thread.start()
        try:
            for version in (12, 13):
                change_reservation(runtime, "change-reservation", dict(
                    propertyId="p1", reservationId="A", expectedReservationVersion=version,
                    checkInAt=f"2026-12-16T{version}:00:00+09:00",
                ))
                assert runtime.delivery.once("pms")
            assert not runtime.delivery.once("pms")
        finally:
            server.shutdown()
            thread.join()
    assert [c["sourceVersion"] for c in calls] == [14, 14, 13, 13]
    assert calls[0] == calls[1] and calls[2] == calls[3]
    assert len(env.sql("SELECT * FROM event_outbox WHERE delivery_attempts=2 AND delivered_at IS NOT NULL")) == 2
