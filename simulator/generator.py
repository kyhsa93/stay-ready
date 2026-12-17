"""Compose 시뮬레이션 생성기 설정과 시작 검증."""

import os
import re
import signal
from datetime import datetime
from decimal import Decimal
from threading import Event

from .seed import settings


def clock_origin(env):
    if "SIM_CLOCK_ORIGIN" not in env:
        return None
    value = env["SIM_CLOCK_ORIGIN"]
    if not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:[.][0-9]+)?(?:Z|[+]00:00)", value):
        raise ValueError("SIM_CLOCK_ORIGIN")
    return datetime.fromisoformat(value)


def validate(env):
    if env.get("SIM_MODE") not in ("demo", "random", "chaos"):
        raise ValueError("SIM_MODE")
    settings(env)
    clock_origin(env)

    def number(key, default, upper):
        value = env.get(key, default)
        if not re.fullmatch("[0-9]+", value) or not 1 <= int(value) <= upper:
            raise ValueError(key)
        return int(value)

    minimum = number("EVENT_INTERVAL_MIN_SECONDS", "3", 3600)
    maximum = number("EVENT_INTERVAL_MAX_SECONDS", "15", 3600)
    if minimum > maximum:
        raise ValueError("EVENT_INTERVAL_MIN_SECONDS")
    number("EVENT_MAX_COUNT", "100", 10000)
    number("EVENT_MAX_PER_MINUTE", "20", 60)
    weights = env.get("EVENT_TYPE_WEIGHTS", "1,1,1,1").split(",")
    if (
        len(weights) != 4
        or any(not re.fullmatch("[0-9]+", w) or int(w) > 100 for w in weights)
        or not sum(map(int, weights))
    ):
        raise ValueError("EVENT_TYPE_WEIGHTS")
    for key, default in (
        ("WEBHOOK_DUPLICATE_PROBABILITY", "0.05"),
        ("WEBHOOK_DELAY_PROBABILITY", "0.10"),
    ):
        value = env.get(key, default)
        if not re.fullmatch(r"[0-9]+(?:[.][0-9]+)?", value) or Decimal(value) > 1:
            raise ValueError(key)
    faults = env.get("CHAOS_FAULTS", "none").split(",")
    allowed = {"reverse", "response-loss", "candidate-taken", "transient", "permanent"}
    if faults != ["none"] and (
        set(faults) - allowed
        or len(set(faults)) != len(faults)
        or {"transient", "permanent"}.issubset(faults)
    ):
        raise ValueError("CHAOS_FAULTS")


def main():
    stop = Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: stop.set())
    validate(os.environ)
    print(f"{os.environ['SIM_MODE']} 생성기 설정 확인 완료, 사건 생성 대기", flush=True)
    stop.wait()


if __name__ == "__main__":
    main()
