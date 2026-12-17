"""SC-03·05·21·38·40의 가상 시각 기반 장애 주입 검사."""

import importlib
from concurrent.futures import ThreadPoolExecutor

import pytest


def policy(mode="chaos", faults="none", duplicate="0", delay="0"):
    env = dict(SIM_MODE=mode, SIM_SEED="tc337", CHAOS_FAULTS=faults,
               WEBHOOK_DUPLICATE_PROBABILITY=duplicate, WEBHOOK_DELAY_PROBABILITY=delay)
    logs = []
    return importlib.import_module("simulator.chaos").Chaos(env, logs.append), logs


def event(version, prop="p1"):
    return dict(producer="pms", eventType="ReservationChanged", propertyId=prop,
                sourceId="A", sourceVersion=version, eventId=f"{prop}-{version}",
                data=dict(reservationId="A", reservationVersion=version))


@pytest.mark.parametrize("mode", ["", "demo", "random"])
def test_no_leak(mode):
    engine, _ = policy(mode, "reverse,response-loss,candidate-taken,permanent", "1", "1")
    assert engine.delivery(event(12), 0) == [event(12)]
    assert engine.ready(31) == []
    for fault in ("response-loss", "candidate-taken", "permanent"):
        assert not engine.take(fault, "A")


@pytest.mark.parametrize("duplicate,delay", [("1", "0"), ("0", "1"), ("1", "1")])
def test_delivery_identity(duplicate, delay):
    engine, logs = policy(duplicate=duplicate, delay=delay)
    result = engine.delivery(event(12), 7)
    if delay == "1":
        assert result == [] and engine.ready(36.99) == []
        result = engine.ready(37)
    assert result == [event(12)] * (1 + int(duplicate))
    assert not engine.ready(38)
    assert logs


def test_reverse_only_same_source():
    engine, _ = policy(faults="reverse")
    assert engine.delivery(event(12), 1) == []
    assert engine.delivery(event(13, "p2"), 2) == [event(13, "p2")]
    assert engine.delivery(event(13), 3) + engine.ready(3) == [event(13), event(12)]
    assert engine.delivery(event(14), 4) == [event(14)]
    assert not engine.ready(32)


def test_reverse_timeout():
    engine, _ = policy(faults="reverse")
    assert not engine.delivery(event(12), 3)
    assert not engine.ready(32.99)
    assert engine.ready(33) == [event(12)]


@pytest.mark.parametrize("fault", ["response-loss", "candidate-taken", "transient", "permanent"])
def test_one_shot(fault):
    engine, logs = policy(faults=fault)
    for other in {"response-loss", "candidate-taken", "transient", "permanent"} - {fault}:
        assert not engine.take(other, "A")
    with ThreadPoolExecutor(max_workers=4) as pool:
        assert sum(pool.map(lambda _: engine.take(fault, "A"), range(12))) == 1
    hits = [r for r in logs if r.get("fault") == fault and r.get("target") == "A"]
    assert len(hits) == 1 and "sequence" in hits[0]


def test_order_and_missing_target():
    engine, logs = policy(faults="candidate-taken,response-loss,transient")
    assert engine.take("transient", "B")
    assert engine.take("response-loss", "A")
    engine.finish()
    assert [r["fault"] for r in logs] == ["transient", "response-loss", "candidate-taken"]
    assert logs[0]["sequence"] < logs[1]["sequence"]
    assert logs[-1]["target"] is None


def test_reverse_waits_for_delayed_newer_version():
    engine, _ = policy(faults="reverse", delay="1")
    assert engine.delivery(event(12), 0) == []
    assert engine.delivery(event(13), 3) == []
    assert engine.ready(30) == []
    assert engine.ready(33) == [event(13), event(12)]
    assert engine.ready(34) == []
