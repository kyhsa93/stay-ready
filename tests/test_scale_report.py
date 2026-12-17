"""SC-01~07·57 성능 보고서 검증과 비교."""

import json
import os
from pathlib import Path
from statistics import median

import pytest


def validate(samples):
    assert len(samples) == 36
    assert {s["days"] for s in samples} in ({1}, {10})
    for size in (1000, 10000, 100000):
        for action in ("list", "check", "event", "approval"):
            rows = [s for s in samples if s["size"] == size and s["action"] == action]
            assert len(rows) >= 3, (size, action)
            assert {s["round"] for s in rows} == {1, 2, 3}
            for s in rows:
                assert s["round"] > 0 and s["warmup"] > 0
                assert (
                    s["count"] == (64 if action == "list" else 8) and s["errors"] == 0
                )
                assert s["throughput"] > 0 and s["p99"] >= s["p95"] > 0
                assert s["sql"] > 0 and s["lock_ms"] >= 0 and s["complete_ms"] > 0
                assert s["notices"] == s["approvals"] == int(action == "approval")
            yield (size, action), rows


def regressions(previous, current):
    for key, rows in previous.items():
        for metric in ("p95", "p99", "complete_ms", "sql", "lock_ms", "throughput"):
            base = [r[metric] for r in rows]
            value = median(r[metric] for r in current[key])
            delta = value - median(base)
            margin = max(
                max(base) - min(base),
                median(base) * 0.2,
                5 if metric == "lock_ms" else 0,
            )
            if (delta if metric != "throughput" else -delta) > margin:
                yield key, metric, median(base), value, margin


def test_comparison():
    def group(p95, throughput):
        return {
            "group": [
                dict(
                    p95=v, p99=v, complete_ms=v, sql=1, lock_ms=0, throughput=throughput
                )
                for v in p95
            ]
        }

    base = group([10, 11, 14], 100)
    assert not list(regressions(base, group([14], 90)))
    assert {m for _, m, *_ in regressions(base, group([16], 70))} == {
        "p95",
        "p99",
        "complete_ms",
        "throughput",
    }
    with pytest.raises(AssertionError):
        dict(validate([]))


def test_scale_report():
    if "SCALE_REPORT" not in os.environ:
        pytest.skip("SCALE_REPORT 경로 필요")

    def read(name):
        return dict(validate(json.loads(Path(os.environ[name]).read_text())))

    current = read("SCALE_REPORT")
    if "SCALE_BASE" in os.environ:
        base = read("SCALE_BASE")
        assert base[1000, "list"][0]["days"] == current[1000, "list"][0]["days"]
        failures = list(regressions(base, current))
        assert not failures, failures
