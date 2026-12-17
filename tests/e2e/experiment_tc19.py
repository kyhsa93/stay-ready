"""SC-19·35·45 고정 가상 이력의 두 운영 방식 비교 및 U11 검산."""

from copy import deepcopy
from datetime import datetime
from itertools import product

import pytest


def at(time):
    return f"2026-12-16T{time}:00+09:00"


def truth(count):
    return {
        f"R{i:03}": dict(
            room={0: "1205", 1: "1305"}.get(i, str(2000 + i)),
            check_in=at("16:00"),
            cancelled=i == 100,
            problem=("fault" if i == 0 else "lost-response" if i == 1 else "delay") if i < count else None,
            ready=i not in (2, 100),
            changes=int(i in (0, 1)),
        )
        for i in range(101)
    }


def trace(count, minutes):
    samples, problems, signals = [], [], []
    for i in range(101):
        rid = f"R{i:03}"
        cancelled = i == 100
        issue = {0: "fault", 1: "lost-response"}.get(i, "delay")
        exceptional = i < count
        ready = [dict(at=at("15:30"), ready=not (exceptional or cancelled))]
        if exceptional and i != 2:
            ready.append(dict(at=at("15:50"), ready=True))
        samples.append(dict(
            reservationId=rid, checkInAt=at("16:00"),
            cancelledAt=at("15:40") if cancelled else None,
            readinessChanges=ready, fullReviewMinutes=0 if cancelled else 0.5,
            exceptionReviewMinutes=minutes if exceptional else 0,
        ))
        if not exceptional:
            continue
        key = dict(reservationId=rid, problemId=issue)
        problems.append(dict(**key, occurredAt=at("15:30")))
        signals.append(dict(**key, kind="alert", at=at("15:31")))
        if i == 0:
            signals.append(dict(**key, kind="operator-approval", at=at("15:32")))
        if i != 2:
            signals.append(dict(**key, kind="automatic-resolution", at=at("15:50")))
        if i < 2:
            room = "1205" if i == 0 else "1305"
            notice = dict(**key, kind="notice", noticeId=f"N{i}", expected=room,
                          observed=room, at=at("15:45"))
            signals.append(notice)
            if i == 1:
                signals.append(dict(notice))
    return dict(samples=samples, problems=problems, observations=signals)


def check_trace(data, reference):
    ids = [s["reservationId"] for s in data["samples"]]
    assert len(ids) == len(reference) and set(ids) == reference.keys()
    problems = {p["reservationId"]: p["problemId"] for p in data["problems"]}
    for sample in data["samples"]:
        rid = sample["reservationId"]
        expected = reference[rid]
        assert sample["checkInAt"] == expected["check_in"]
        assert bool(sample["cancelledAt"]) == expected["cancelled"]
        assert problems.get(rid) == expected["problem"]
        assert sample["readinessChanges"][-1]["ready"] == expected["ready"]
        notices = [s for s in data["observations"] if s["reservationId"] == rid and s["kind"] == "notice"]
        assert len(notices) == (2 if rid == "R001" else expected["changes"])
        assert len({s["noticeId"] for s in notices}) == expected["changes"]
        for notice in notices:
            assert notice["observed"] == notice["expected"] == expected["room"]



def replay(env, data, run, method, count, minutes, injected=False):
    if not injected:
        check_trace(data, truth(count))
    env.control("app", "run-evaluation", propertyId="p1", runId=run,
                comparisonId="trial", method=method, **data)
    response = env.request("app", "GET", "/api/v1/evaluation-runs/" + run, actor="evaluator")
    assert response.status_code == 200
    report = response.json()
    assert report["sampleSize"] == 100
    result, = report["comparisons"]
    assert result["method"] == method
    assert result["exceptionFraction"] == pytest.approx(count / 100)
    full = method == "full-review"
    reviewed = sum(row["fullReviewMinutes" if full else "exceptionReviewMinutes"] > 0
                   for row in data["samples"])
    assert reviewed == (100 if full else count)
    elapsed = 50 if full else count * minutes
    assert result["reviewSeconds"] == elapsed * 60
    expected = {
        "on-time-readiness": (99, 100),
        "review-time-reduction": (50 - elapsed, 50),
        "automatic-resolution": (count - 2, count),
        "miss-rate": (int(injected), count),
        "false-alarm-rate": (0, 100 - count),
    }
    stored = env.sql("SELECT metric,numerator,denominator FROM evaluation_metric WHERE run_id=%s", (run,))
    assert {r["metric"]: (r["numerator"], r["denominator"]) for r in stored} == expected
    for name, (num, den) in expected.items():
        metric = result["metrics"][name]
        assert (metric["numerator"], metric["denominator"]) == (num, den)
        assert metric["value"] == pytest.approx(num / den)
    rows = [(c["kind"], c["reservationId"], datetime.fromisoformat(c["occurredAt"].replace("Z", "+00:00")),
             c["expected"], c["observed"]) for c in report["cases"]]
    errors = [
        ("wrong-room-notice", "R000", datetime.fromisoformat(at("15:45")), "1205", "1203"),
        ("miss", "R002", datetime.fromisoformat(at("15:30")), "detected", "missed"),
    ] if injected else []
    assert sorted(rows) == sorted(errors)
    print(run, method, reviewed, elapsed, expected, report["cases"])


def test_tc19(env):
    for count, minutes in product((5, 10), (1, 2)):
        data = trace(count, minutes)
        for method in ("full-review", "exception-review"):
            replay(env, data, f"trial-{count}-{minutes}-{method}", method, count, minutes)
    copy = deepcopy(trace(5, 2))
    signals = copy["observations"]
    next(s for s in signals if s.get("noticeId") == "N0")["observed"] = "1203"
    copy["observations"] = [s for s in signals if s["reservationId"] != "R002"]
    replay(env, copy, "injected", "exception-review", 5, 2, True)
