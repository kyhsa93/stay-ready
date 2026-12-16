"""TC-35·45. 실험 실행기가 원본 관측 기록을 집계한 결과를 검증한다."""

import pytest


@pytest.mark.parametrize(
    "c_ready_at,expected_on_time", [("16:00:00", 2), ("16:00:01", 1)]
)
def test_evaluation_from_observations(env, c_ready_at, expected_on_time):
    def at(time):
        return f"2026-12-16T{time}+09:00"

    run_id = "experiment"
    comparison = "exceptions"
    # 실행기에 전달하는 입력에는 집계 결과나 사례 분류가 없다.
    samples = [
        {
            "reservationId": name,
            "checkInAt": at("16:00:00"),
            "cancelledAt": at("15:58:00") if name == "D" else None,
            "readinessChanges": [
                {"at": at(time), "ready": ready} for time, ready in readiness
            ],
            "fullReviewMinutes": 25,
            "exceptionReviewMinutes": minutes,
        }
        for name, readiness, minutes in [
            ("A", [("15:50:00", True), ("15:59:59", False)], 30),
            ("B", [("15:59:59", True)], 20),
            ("C", [(c_ready_at, True)], 0),
            ("D", [("15:45:00", True)], 10),
        ]
    ]
    env.control(
        "app",
        "run-evaluation",
        runId=run_id,
        propertyId="p1",
        comparisonId=comparison,
        samples=samples,
        problems=[
            {"reservationId": "A", "problemId": p, "occurredAt": at("15:40:00")}
            for p in ("access", "cleaning")
        ],
        observations=[
            {
                "reservationId": "A",
                "problemId": "access",
                "kind": "alert",
                "at": at("15:41:00"),
            },
            {
                "reservationId": "A",
                "problemId": "access",
                "kind": "automatic-resolution",
                "at": at("15:42:00"),
            },
            {
                "reservationId": "B",
                "problemId": None,
                "kind": "alert",
                "at": at("15:45:00"),
            },
            {
                "reservationId": "B",
                "problemId": None,
                "kind": "alert",
                "at": at("15:46:00"),
            },
        ],
    )
    expected = {
        "on-time-readiness": (expected_on_time, 3),
        "review-time-reduction": (40, 100),
        "automatic-resolution": (1, 2),
        "miss-rate": (1, 2),
        "false-alarm-rate": (1, 2),
    }
    rows = env.sql(
        "SELECT metric,numerator,denominator FROM evaluation_metric "
        "WHERE run_id=%s AND comparison_id=%s",
        (run_id, comparison),
    )
    assert {r["metric"]: (r["numerator"], r["denominator"]) for r in rows} == expected
    cases = env.sql(
        "SELECT reservation_id,problem_id,kind FROM evaluation_case "
        "WHERE run_id=%s AND comparison_id=%s",
        (run_id, comparison),
    )
    assert {(r["reservation_id"], r["problem_id"], r["kind"]) for r in cases} == {
        ("A", "cleaning", "miss"),
        ("B", None, "false-alarm"),
    }
    tables = (
        "evaluation_run",
        "evaluation_metric",
        "evaluation_case",
        "evaluation_sample",
        "evaluation_problem",
        "evaluation_property",
        "evaluation_comparison",
    )
    before = env.snapshot(*tables)
    response = env.request(
        "app", "GET", f"/api/v1/evaluation-runs/{run_id}", actor="evaluator"
    )
    assert response.status_code == 200, response.text
    report = response.json()
    assert report["runId"] == run_id and report["sampleSize"] == 3
    assert sorted(
        (r["reservationId"], r["problemId"], r["kind"]) for r in report["cases"]
    ) == sorted((r["reservation_id"], r["problem_id"], r["kind"]) for r in cases)
    (result,) = report["comparisons"]
    metrics = result["metrics"]
    assert len(metrics) == len(expected)
    if isinstance(metrics, list):
        metrics = {row["metric"]: row for row in metrics}
    assert metrics.keys() == expected.keys()
    for name, (num, den) in expected.items():
        assert (metrics[name]["numerator"], metrics[name]["denominator"]) == (num, den)
        assert metrics[name]["value"] == pytest.approx(num / den)
    assert env.snapshot(*tables) == before
