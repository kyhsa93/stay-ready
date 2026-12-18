"""SC-13·14·39 구성 검사와 선택 실행하는 격리 기동 검사."""

import json
import os
import subprocess
import time
import uuid
from datetime import datetime
from pathlib import Path
from urllib.request import ProxyHandler, build_opener

import pytest

ROOT = Path(__file__).resolve().parents[1]
MODES = ("demo", "random", "chaos")
LIVE = pytest.mark.skipif(os.getenv("RUN_SIM_STARTUP") != "1", reason="격리 기동 선택 필요")


@pytest.fixture
def run():
    project = "sr332-" + uuid.uuid4().hex[:12]
    settings = {k: os.environ[k] for k in ("HOME", "PATH", "DOCKER_HOST") if k in os.environ}
    settings.update(BACKEND_PORT="0", FRONTEND_PORT="0", SIM_ROOM_COUNT="4",
                    SIM_RESERVATION_COUNT="2", SIM_PROPERTY_COUNT="1", SIM_SEED="tc332",
                    E2E_CLOCK="2026-12-16T23:58:00+09:00", EVENT_MAX_COUNT="1")

    def execute(mode, *args, bad=None, timeout=30, check=True):
        options = ["-f", "tests/compose.simulation.yaml"] if mode else []
        if args[:2] == ("down", "--volumes") and "--rmi" not in args:
            args = (*args, "--rmi", "local")
        return subprocess.run(
            ["docker", "compose", "--env-file", "/dev/null", "-f", "compose.yaml",
             *options, "-p", project + ("-sim" if mode else ""), *args],
            cwd=ROOT, env={**settings, "SIM_MODE": mode, **(bad or {})},
            stdout=subprocess.PIPE, timeout=timeout, check=check, text=True,
        )

    return execute


def services(run, mode):
    config = json.loads(run(mode, "config", "--format", "json").stdout)
    for volume in config.get("volumes", {}).values():
        assert not volume.get("external") and volume["name"].startswith(config["name"] + "_")
    for name, service in config["services"].items():
        assert service.get("network_mode") != "host"
        for mount in service.get("volumes", []):
            assert mount["type"] != "bind" or mount.get("read_only")
        for port in service.get("ports", []):
            assert name in {"frontend", "backend"} and port["host_ip"] == "127.0.0.1"
    return config["services"]


def test_default(run):
    enabled = services(run, "")
    assert {"frontend", "backend", "database", "localstack"} <= enabled.keys()
    assert set(enabled) == {"database", "localstack", "backend", "frontend", "simulator"}
    for name in ("backend", "simulator"):
        env = enabled[name]["environment"]
        assert env["E2E_CLOCK"] == env["SIM_CLOCK_ORIGIN"]
    assert all(m["target"] != "/run/stayready" for v in enabled.values() for m in v.get("volumes", []))
    assert "simulator" in enabled
    assert not enabled["simulator"].get("ports")
    assert any(v["target"] == "/examples.sql" for v in enabled["simulator"]["volumes"])
    dependency = enabled["backend"]["depends_on"]["simulator"]
    assert dependency["condition"] == "service_healthy"
    assert dependency.get("required", True)
    assert not {"MYSQL_PWD", "E2E_TOKENS"}.intersection(enabled["backend"]["environment"])


@pytest.mark.parametrize("mode", MODES)
def test_profiles(run, mode):
    enabled = services(run, mode)
    assert "configure" in enabled and "seed" in enabled
    env = enabled["backend"]["environment"]
    assert "SIM_CLOCK_ORIGIN" not in env
    assert env["SPRING_CONFIG_IMPORT"] == "file:/run/stayready/simulation.properties"
    assert {"simulator", "event-generator"} <= enabled.keys()
    assert all(v["target"] != "/examples.sql" for v in enabled["simulator"]["volumes"])
    assert "restore_examples" not in " ".join(enabled["simulator"]["command"])
    mounts = {v["target"]: v for v in enabled["database"]["volumes"]}
    assert mounts["/var/lib/mysql"]["source"] == "simulation-data"
    base = {v["target"]: v for v in services(run, "")["database"]["volumes"]}
    assert mounts.keys() == base.keys() - {"/docker-entrypoint-initdb.d/05-examples.sql"}
    properties = "/docker-entrypoint-initdb.d/04-properties.sql"
    assert mounts[properties]["source"].endswith("/tests/first-property.sql")
    for target in mounts.keys() - {"/var/lib/mysql", properties}:
        assert mounts[target] == base[target]
    for key in ("MYSQL_HOST", "MYSQL_PORT", "MYSQL_DATABASE", "MYSQL_USER", "E2E_URLS", "SIM_NETWORK"):
        assert env[key] == enabled["simulator"]["environment"][key]
    for key in ("MYSQL_HOST", "MYSQL_PORT", "MYSQL_DATABASE", "MYSQL_USER", "MYSQL_PWD"):
        assert enabled["seed"]["environment"][key] == enabled["simulator"]["environment"][key]
    for key in ("E2E_URLS", "E2E_TOKENS", "SIM_NETWORK"):
        assert enabled["event-generator"]["environment"][key] == enabled["simulator"]["environment"][key]
    assert enabled["configure"]["build"]["context"].endswith("/simulator")
    shared = {enabled[name]["image"] for name in ("simulator", "seed", "event-generator")}
    assert len(shared) == 1 and shared.pop().endswith("-configure")
    for name in ("simulator", "seed", "event-generator"):
        assert "build" not in enabled[name]
        assert enabled[name]["pull_policy"] == "never"
    assert not {"MYSQL_PWD", "E2E_TOKENS"}.intersection(enabled["backend"]["environment"])
    for name in ("backend", "simulator"):
        assert enabled["event-generator"]["depends_on"][name]["condition"] == "service_healthy"
    assert enabled["frontend"]["depends_on"]["backend"]["condition"] == "service_healthy"


@LIVE
@pytest.mark.parametrize("mode,bad", [
    ("demo,chaos", {}),
    ("unknown", {}),
    ("demo", {"E2E_CLOCK": "2026-12-16T15:00:00"}),
    ("random", {"SIM_RESERVATION_COUNT": "4"}),
    ("chaos", {"EVENT_MAX_COUNT": "0"}),
], ids=["multiple", "unknown", "clock", "reservations", "events"])
def test_reject_before_database(run, mode, bad):
    services(run, "demo")
    try:
        result = run(mode, "up", "-d", bad=bad, check=False, timeout=300)
        assert result.returncode != 0
        state = run(mode, "ps", "-a", "--format", "json").stdout
        for line in state.splitlines():
            row = json.loads(line)
            if row["Service"] in {"database", "backend", "simulator", "event-generator"}:
                assert row["State"] == "created"
    finally:
        run(mode, "down", "--volumes", timeout=90)


FAULT = """
import json, os, urllib.request
payload = dict(service="housekeeping", action="set-room-condition",
               details=dict(propertyId="p1", roomId="1203", cleaned=True,
                            inspected=True, outOfService=True))
token = json.loads(os.environ["E2E_TOKENS"])["worker"]
request = urllib.request.Request("http://127.0.0.1:8102/__control", json.dumps(payload).encode(),
                                 {"Content-Type":"application/json", "Authorization":"Bearer " + token})
with urllib.request.urlopen(request, timeout=5) as response:
    print(json.load(response)["eventId"])
"""


def until(predicate, seconds):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if predicate():
            return
        time.sleep(1)
    pytest.fail(f"{seconds}초 내에 기대 상태 미도달")


def summary(run, mode):
    address = run(mode, "port", "frontend", "3000").stdout.strip()
    assert address.startswith("127.0.0.1:")
    url = f"http://{address}/api/v1/properties/p1/readiness-summary"
    with build_opener(ProxyHandler({})).open(url, timeout=5) as response:
        return json.load(response)


@LIVE
@pytest.mark.parametrize("profile", MODES)
def test_clock_webhook_and_isolation(run, profile):
    mode = ""

    def sql(statement):
        return run(mode, "exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                   "test", statement).stdout.strip()

    def boot(*targets):
        run(mode, "up", "--wait", "--wait-timeout", "180", *targets, timeout=600)

    services(run, "")
    services(run, profile)
    try:
        boot("frontend")
        sql("CREATE TABLE tc332 (n INT); INSERT INTO tc332 VALUES (332)")
        run(mode, "down", timeout=90)
        mode = profile
        boot("frontend", "simulator")
        assert sql("SHOW TABLES LIKE 'tc332'") == ""
        assert sql("SELECT COUNT(*) FROM mock_reservation WHERE property_id='p1'") == "2"
        before = summary(run, mode)
        assert before["localDate"] == "2026-12-16" and before["total"] == 2
        event = run(mode, "exec", "-T", "simulator", "python", "-c", FAULT).stdout.strip()
        assert event and all(c.isalnum() or c in "_.:-" for c in event)
        where = f" WHERE producer='housekeeping' AND event_id='{event}'"
        until(lambda: sql("SELECT COUNT(*) FROM event_outbox" + where + " AND delivered_at IS NOT NULL") == "1", 15)
        until(lambda: summary(run, mode)["urgent"] == 1, 25)
        receipts = "SELECT subscriber,processed_at FROM subscriber_receipt" + where + " ORDER BY subscriber"
        first = sql(receipts)
        assert "readiness" in first
        sql("UPDATE event_outbox SET next_attempt_at=DATE_ADD(delivered_at,INTERVAL 5 SECOND),"
            "delivered_at=NULL" + where)
        until(lambda: sql("SELECT delivery_attempts FROM event_outbox" + where + " AND delivered_at IS NOT NULL") == "2", 20)
        assert sql("SELECT COUNT(*) FROM event_inbox" + where) == "1"
        assert sql(receipts) == first
        until(lambda: summary(run, mode)["localDate"] == "2026-12-17", 150)
        after = summary(run, mode)
        assert after["total"] == 0
        assert datetime.fromisoformat(after["asOf"]) > datetime.fromisoformat(before["asOf"])
        run(mode, "down", timeout=90)
        mode = ""
        boot("frontend")
        assert sql("SELECT n FROM tc332") == "332"
    finally:
        run("", "down", "--volumes", timeout=90)
        run(profile, "down", "--volumes", timeout=90)


def test_single_configuration(run):
    enabled = services(run, "")
    assert not run("", "config", "--profiles").stdout.strip()
    assert not {"reset-mode", "seed", "event-generator"}.intersection(enabled)
    for mode in MODES:
        for options, env in [([], {"COMPOSE_PROFILES": mode}), (["--profile", mode], {})]:
            result = run("", *options, "config", "--services", bad=env)
            assert set(result.stdout.split()) == set(enabled)


@LIVE
def test_repeat_default(run):
    services(run, "")
    project = json.loads(run("", "config", "--format", "json").stdout)["name"]
    selector = f"label=com.docker.compose.project={project}"

    def docker(*args):
        return subprocess.check_output(["docker", *args], text=True).strip()

    def sql(statement):
        return run("", "exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                   "test", statement).stdout.strip()

    networks = set()
    try:
        for cycle in range(3):
            run("", "up", "--wait", timeout=600)
            network = docker("network", "ls", "--no-trunc", "-q", "--filter", selector)
            assert network and network not in networks
            networks.add(network)
            ids = run("", "ps", "-q", "--status", "running").stdout.split()
            assert len(ids) == 5
            for row in json.loads(docker("inspect", *ids)):
                assert {n["NetworkID"] for n in row["NetworkSettings"]["Networks"].values()} == {network}
            if cycle == 0:
                sql("UPDATE mock_reservation SET reservation_version=426 WHERE reservation_id='SAMPLE-1207'")
            assert sql("SELECT reservation_version FROM mock_reservation WHERE reservation_id='SAMPLE-1207'") == "426"
            assert sql("SELECT COUNT(*) FROM mock_reservation WHERE status='confirmed'") == "40"
            run("", "down", timeout=90)
            assert not docker("ps", "-aq", "--filter", selector)
            assert not docker("network", "ls", "-q", "--filter", selector)
    finally:
        run("", "down", "--volumes", timeout=90)
