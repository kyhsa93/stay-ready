from concurrent.futures import ThreadPoolExecutor
from tests.e2e.test_services import COMMANDS, P
from datetime import datetime

import requests

from simulator.runtime import Runtime, running
from tests.e2e.test_services import seed


def test_condition(env):
    seed(env)
    runtime = Runtime(env.variables)

    def get(prop):
        return requests.get(
            env.urls["housekeeping"]
            + f"/api/v1/properties/{prop}/rooms/1203/condition",
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            timeout=2,
        )

    with running(runtime):
        assert get("p2").status_code == 404
        env.sql("INSERT INTO mock_room VALUES ('p2','1203','1203','standard')")
        env.sql(
            "INSERT INTO mock_room_condition VALUES ('p2','1203',0,0,1,'other',9,UTC_TIMESTAMP())"
        )
        for cleaned, inspected, fault, staff in (
            (1, 1, 0, "staff"),
            (0, 1, 0, None),
            (1, 0, 0, None),
            (1, 1, 1, None),
        ):
            env.sql(
                """UPDATE mock_room_condition SET cleaned=%s, inspected=%s, out_of_service=%s,
                assignee_id=%s WHERE property_id='p1' AND room_id='1203'""",
                (cleaned, inspected, fault, staff),
            )
            before = env.snapshot("mock_room_condition")
            response = get("p1")
            assert response.status_code == 200
            data = response.json()
            assert data["cleaned"] is bool(cleaned)
            assert data["inspected"] is bool(inspected)
            assert data["outOfService"] is bool(fault)
            assert data["assigneeId"] == staff and data["sourceVersion"] == 1
            assert datetime.fromisoformat(data["observedAt"]) == runtime.clock
            assert get("p2").json()["assigneeId"] == "other"
            assert env.snapshot("mock_room_condition") == before


def test_alert(env):
    seed(env)
    _, path, body, _ = COMMANDS[-1]
    url = env.urls["housekeeping"] + P + path

    def send(key, **changes):
        return requests.put(
            url + key,
            headers={"Authorization": "Bearer " + env.tokens["worker"]},
            json=dict(body, **changes),
            timeout=3,
        )

    with running(Runtime(env.variables)):
        assert send("wrong", roomId="1205").status_code == 409
        assert send("watch", priority="watch").status_code == 201
        assert send("watch", priority="watch").status_code == 200
        with ThreadPoolExecutor(2) as pool:
            assert sorted(r.status_code for r in pool.map(send, ["a", "b"])) == [
                201,
                409,
            ]
        assert send("again", problemId="delay-2").status_code == 201
        env.sql(
            "UPDATE mock_room_condition SET assignee_id=NULL WHERE property_id='p1'"
        )
        assert send("missing", problemId="delay-3").status_code == 409
        assert env.sql(
            "SELECT problem_id,priority FROM mock_housekeeping_alert WHERE assignee_id='staff' AND sent_at IS NOT NULL ORDER BY problem_id,priority"
        ) == [
            dict(problem_id="delay-1", priority="urgent"),
            dict(problem_id="delay-1", priority="watch"),
            dict(problem_id="delay-2", priority="urgent"),
        ]
        assert (
            len(env.sql("SELECT * FROM mock_command_receipt WHERE status='succeeded'"))
            == 3
        )
