from datetime import datetime, timedelta, timezone

import pytest

from simulator.generator import validate
from simulator.runtime import Runtime
from tests.sim_network import settings


@pytest.mark.parametrize("mode", ["demo", "random", "chaos"])
def test_limits(mode):
    validate(dict(SIM_MODE=mode))
    validate(dict(
        SIM_MODE=mode, EVENT_MAX_COUNT="10000", EVENT_MAX_PER_MINUTE="60",
        EVENT_INTERVAL_MIN_SECONDS="1", EVENT_INTERVAL_MAX_SECONDS="3600",
        EVENT_TYPE_WEIGHTS="0,100,0,0", WEBHOOK_DELAY_PROBABILITY="1",
        WEBHOOK_DUPLICATE_PROBABILITY="0", CHAOS_FAULTS="reverse,transient",
    ))


@pytest.mark.parametrize("key,value", [
    ("SIM_MODE", "random,demo"), ("SIM_PROPERTY_COUNT", "11"),
    ("SIM_RESERVATION_COUNT", "100"), ("SIM_SEED", ""),
    ("EVENT_MAX_COUNT", "0"), ("EVENT_MAX_PER_MINUTE", "61"),
    ("EVENT_INTERVAL_MIN_SECONDS", "16"), ("EVENT_INTERVAL_MAX_SECONDS", "3601"),
    ("EVENT_TYPE_WEIGHTS", "0,0,0,0"), ("EVENT_TYPE_WEIGHTS", "1,101,0,0"),
    ("EVENT_TYPE_WEIGHTS", "1,1,1"), ("WEBHOOK_DELAY_PROBABILITY", "NaN"),
    ("WEBHOOK_DUPLICATE_PROBABILITY", "1.00000000000000001"),
    ("CHAOS_FAULTS", "none,reverse"), ("CHAOS_FAULTS", "reverse,reverse"),
    ("CHAOS_FAULTS", "permanent,transient"), ("CHAOS_FAULTS", "unknown"),
    ("E2E_CLOCK", "2026-12-16T15:00:00"), ("SIM_CLOCK_ORIGIN", "2026-12-16"),
])
def test_reject_invalid_config(key, value):
    with pytest.raises(ValueError):
        validate({"SIM_MODE": "chaos", key: value})


def test_shared_clock():
    origin = datetime.now(timezone.utc) - timedelta(minutes=3)
    env = dict(settings(), SIM_CLOCK_ORIGIN=origin.isoformat(), SIM_PROPERTY_COUNT="1",
               E2E_CLOCK="2026-12-16T23:58:00+09:00")
    runtime = Runtime(env)
    assert runtime.properties == {"p1"}
    before = datetime.now(timezone.utc)
    elapsed = runtime.clock - datetime.fromisoformat(env["E2E_CLOCK"])
    assert before - origin <= elapsed <= datetime.now(timezone.utc) - origin
    assert runtime.clock.day == 17
    for fixed in (settings(), dict(settings(False), SIM_CLOCK_ORIGIN=origin.isoformat())):
        assert Runtime(fixed).clock == datetime.fromisoformat(fixed["E2E_CLOCK"])


def test_default_compose_clock():
    origin = datetime.now(timezone.utc) - timedelta(minutes=3)
    runtime = Runtime(dict(
        settings(), SIM_MODE="", SIM_PROPERTY_COUNT="2", E2E_CONTROL_ENABLED="0",
        E2E_CLOCK=origin.isoformat(), SIM_CLOCK_ORIGIN=origin.isoformat(),
    ))
    assert runtime.properties == {"p1", "p2"}
    assert not runtime.controls and not runtime.chaos.enabled
    before = datetime.now(timezone.utc)
    observed = runtime.observation_time(origin)
    assert before <= observed <= datetime.now(timezone.utc)
