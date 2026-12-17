"""Compose 시뮬레이션 생성기 설정과 시작 검증."""

import os
import re
import signal
import json
import time
from collections import deque
from http.client import HTTPConnection, HTTPException
from random import Random
from .planning import plan
from .demo import start_demo
from datetime import datetime, timedelta
from decimal import Decimal
from threading import Event

from .seed import settings
from .run_log import run_log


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


class Generator:
    def __init__(self, env, control, emit, clock=None):
        validate(env)
        if env["SIM_MODE"] not in ("random", "chaos"):
            raise ValueError("SIM_MODE")
        self.control, self.emit, self.clock = control, run_log(env, emit), clock
        self.rng = Random(env.get("SIM_SEED", "stayready"))
        self.weights = list(map(int, env.get("EVENT_TYPE_WEIGHTS", "1,1,1,1").split(",")))
        self.minimum = int(env.get("EVENT_INTERVAL_MIN_SECONDS", "3"))
        self.maximum = int(env.get("EVENT_INTERVAL_MAX_SECONDS", "15"))
        self.count = int(env.get("EVENT_MAX_COUNT", "100"))
        self.limit = int(env.get("EVENT_MAX_PER_MINUTE", "20"))
        self.scheduled = datetime.fromisoformat(env.get("E2E_CLOCK", "2026-12-16T15:30:00+09:00"))
        self.window = deque()
        self.sequence = 0
        self.due = None
        self.paused = False

    def pause(self):
        self.paused = True

    def resume(self):
        self.paused = False

    def schedule(self, now):
        delay = self.rng.randint(self.minimum, self.maximum)
        self.scheduled += timedelta(seconds=delay)
        self.due = now + delay

    def tick(self, now, stopped):
        if self.paused or stopped() or self.sequence >= self.count:
            return
        if self.due is None:
            self.schedule(now)
        if now < self.due:
            return
        while self.window and self.window[0] <= now - 60:
            self.window.popleft()
        if len(self.window) >= self.limit:
            self.due = self.window[0] + 60
            return
        self.due = now + self.minimum
        try:
            snapshot = self.control("pms", "generator-state", {})
        except (OSError, HTTPException, ValueError):
            self.emit(dict(kind="wait", reason="state-unavailable"))
            return
        if self.paused or stopped() or snapshot["pending"] >= 100 or snapshot["failed"]:
            return
        before = self.rng.getstate()
        change = plan(snapshot, self.weights, self.rng)
        if self.paused:
            self.rng.setstate(before)
            return
        if change is None:
            return
        service, action, details = change
        if stopped():
            return
        self.sequence += 1
        self.emit(dict(kind="plan", producer=service, sequence=self.sequence, scheduledAt=self.scheduled.isoformat(),
                       eventType=action, target={k: v for k, v in details.items() if k.endswith("Id")},
                       sourceVersion=details.get("expectedSourceVersion", details.get("expectedReservationVersion"))))
        if stopped():
            return
        sent = self.clock() if self.clock else now
        self.window.append(sent)
        self.schedule(sent)
        try:
            result = self.control(service, action, details)
        except (OSError, HTTPException, ValueError):
            self.emit(dict(kind="skipped", producer=service, sequence=self.sequence, reason="rejected-or-unconfirmed"))
        else:
            self.emit(dict(kind="committed", producer=service, sequence=self.sequence,
                           eventId=result["eventId"], sourceVersion=result["sourceVersion"]))


def transport(env):
    urls = json.loads(env["E2E_URLS"])
    ports = {"pms": 8101, "housekeeping": 8102}
    if env.get("SIM_NETWORK") != "compose" or any(
        urls.get(key) != f"http://simulator:{port}" for key, port in ports.items()
    ):
        raise ValueError("E2E_URLS")
    token = json.loads(env["E2E_TOKENS"])["worker"]

    def control(service, action, details):
        client = HTTPConnection("simulator", ports[service], timeout=5)
        try:
            payload = json.dumps(dict(service=service, action=action, details=details))
            client.request("POST", "/__control", payload, {
                "Authorization": "Bearer " + token, "Content-Type": "application/json",
            })
            response = client.getresponse()
            if response.status != 200:
                raise OSError(response.status)
            return json.load(response)
        finally:
            client.close()

    return control


def main():
    stop = Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: stop.set())
    validate(os.environ)
    if os.environ["SIM_MODE"] == "demo":
        event = start_demo(transport(os.environ))
        print(json.dumps(dict(kind="demo", eventId=event)), flush=True)
    elif os.environ["SIM_MODE"] in ("random", "chaos"):
        worker = Generator(os.environ, transport(os.environ),
                           lambda row: print(json.dumps(row), flush=True), time.monotonic)
        signal.signal(signal.SIGUSR1, lambda *_: worker.pause())
        signal.signal(signal.SIGUSR2, lambda *_: worker.resume())
        print("생성 제어 준비 완료", flush=True)
        while not stop.is_set() and worker.sequence < worker.count:
            if worker.paused:
                stop.wait(0.2)
                continue
            worker.tick(time.monotonic(), stop.is_set)
            if worker.due is not None:
                stop.wait(min(0.2, max(0, worker.due - time.monotonic())))
    else:
        print(f"{os.environ['SIM_MODE']} 생성기 설정 확인 완료, 사건 생성 대기", flush=True)
    stop.wait()


if __name__ == "__main__":
    main()
