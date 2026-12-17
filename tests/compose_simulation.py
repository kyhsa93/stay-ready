"""Compose 시뮬레이션 구현 전후에 명시적으로 실행한다."""

import json
import os
import subprocess
import time
import uuid
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]


def compose(project, mode, *args, timeout=15, stdin=None):
    settings = {
        "SIM_MODE": mode,
        "SIM_SEED": "tc329",
        "EVENT_MAX_COUNT": "3",
        "EVENT_INTERVAL_MIN_SECONDS": "1",
        "EVENT_INTERVAL_MAX_SECONDS": "1",
        "E2E_CLOCK": "2026-12-16T15:30:00+09:00",
        "BACKEND_PORT": "0",
        "FRONTEND_PORT": "0",
    }
    options = ["-f", "tests/compose.simulation.yaml"] if mode else []
    if args[:2] == ("down", "--volumes") and "--rmi" not in args:
        args = (*args, "--rmi", "local")
    return subprocess.run(
        ["docker", "compose", "-f", "compose.yaml", *options, "-p", project, *args],
        cwd=ROOT, input=stdin,
        env={**os.environ, **settings},
        check=True,
        stdout=subprocess.PIPE,
        timeout=timeout,
        text=True,
    ).stdout


def services(project, mode):
    config = json.loads(compose(project, mode, "config", "--format", "json"))
    return config["services"]


def test_default_has_no_generator():
    assert "event-generator" not in set(services("sr329-default", ""))


@pytest.mark.parametrize("mode", ["demo", "random", "chaos"])
def test_internal_profile(mode):
    enabled = services("sr329-check", mode)
    assert {"event-generator", "simulator", "backend", "frontend"} <= set(enabled)
    for name, service in enabled.items():
        assert service.get("network_mode") != "host", name
        if name not in {"backend", "frontend"}:
            assert not service.get("ports"), name


def project():
    return "sr329-" + uuid.uuid4().hex


def read_plan(logs):
    rows = {}
    for line in logs.splitlines():
        if not line.startswith("{"):
            continue
        entry = json.loads(line)
        if entry.get("kind") != "plan":
            continue
        sequence = entry["sequence"]
        assert sequence not in rows
        rows[sequence] = tuple(
            entry[key] for key in ("scheduledAt", "eventType", "target", "sourceVersion")
        )
    assert set(rows) <= {1, 2, 3}
    return [rows[key] for key in sorted(rows)]


def run_random():
    name = project()
    enabled = services(name, "random")
    assert "event-generator" in set(enabled), "random 모드에서 사건 생성기가 기동 대상에 없습니다"
    assert "simulator" in set(enabled)
    config = json.loads(compose(name, "random", "config", "--format", "json"))
    for volume in config.get("volumes", {}).values():
        assert not volume.get("external") and volume["name"].startswith(name + "_")
    for service in enabled.values():
        assert not any(
            mount["type"] == "bind" and not mount.get("read_only")
            for mount in service.get("volumes", [])
        )
    try:
        compose(name, "random", "up", "--build", "-d", timeout=600)
        deadline = time.monotonic() + 90
        while time.monotonic() < deadline:
            logs = compose(
                name, "random", "logs", "--no-log-prefix", "--no-color", "event-generator",
                timeout=max(0.1, deadline - time.monotonic()),
            )
            plan = read_plan(logs)
            if len(plan) == 3:
                return plan
            time.sleep(0.5)
        pytest.fail("90초 안에 사건 3건의 계획을 관측하지 못했습니다")
    finally:
        compose(name, "random", "down", "--volumes", timeout=90)


def test_replay_same_inputs():
    assert run_random() == run_random()
