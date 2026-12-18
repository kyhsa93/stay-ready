"""SC-11 정기 검사와 운영자 이력의 기록 경계."""

from test_operator import P, R, call
from test_webhooks import seed_arrival


def test_scheduled_history(env):
    seed_arrival(env)
    env.sql("UPDATE mock_room_condition SET out_of_service=0,cleaned=0")
    env.control("app", "pause-subscriber", subscriber="readiness")
    env.control("app", "pause-subscriber", subscriber="room-change")
    env.control("app", "pause-dispatch")

    def run(number, manual=False):
        env.control("app", "set-clock", at=f"2026-12-16T15:30:{number:02d}+09:00")
        if manual:
            response = call(env, "POST", R + "/readiness-checks",
                            headers={"Idempotency-Key": f"manual-{number}"})
        else:
            response = call(env, "PUT", P + f"/readiness-checks/batch-{number}",
                            actor="worker", json={"localDate": "2026-12-16"})
        assert response.status_code == 201
        env.until(lambda: len(env.sql(
            "SELECT check_id FROM readiness_check WHERE reservation_id='A' AND status='completed'"
        )) == number)
        return env.sql(
            "SELECT result,reason FROM reservation_history "
            "WHERE reservation_id='A' AND kind='recheck' ORDER BY history_id"
        )

    first = run(1)
    assert len(first) == 1 and "cleaning-incomplete" in first[0]["reason"]
    assert run(2) == first
    env.sql("UPDATE mock_room_condition SET cleaned=1,inspected=0,source_version=9")
    changed = run(3)
    assert len(changed) == 2 and "inspection-incomplete" in changed[-1]["reason"]
    assert changed[0]["result"] == changed[1]["result"]
    assert run(4, manual=True) == changed + [changed[-1]]
    env.sql("UPDATE mock_room_condition SET inspected=1,source_version=10")
    ready = run(5)
    assert len(ready) == 4 and ready[-1]["result"] == "ready"
    assert run(6) == ready

    env.sql("""INSERT INTO reservation_history
        (property_id,reservation_id,occurred_at,kind,result,reason)
        VALUES ('p1','A','2026-12-16 06:30:07','recheck','failed','check-execution-failed')""")
    before = env.snapshot("readiness_check", "reservation_history")
    history = call(env, "GET", P + "/reservations/A/history")
    assert history.status_code == 200
    checks = [row for row in history.json()["items"] if row["kind"] == "recheck"]
    assert [(row["result"], row["reason"]) for row in checks] == [
        ("failed", "check-execution-failed"),
        ("not-ready", changed[-1]["reason"]),
    ]
    assert env.snapshot("readiness_check", "reservation_history") == before
