import os
import time

import pytest

from tests.compose_startup import run, services


def snapshot(run):
    query = (
        "SHOW GLOBAL STATUS WHERE Variable_name IN ('Connections','Com_select','Com_commit');"
        "SELECT COUNT(*) FROM event_outbox WHERE delivered_at IS NULL"
    )
    rows = run("", "exec", "-T", "database", "sh", "-c",
               'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
               "test", query).stdout.splitlines()
    assert rows.pop() == "0"
    return {key: int(value) for key, value in (row.split() for row in rows)}


def measure(run, target):
    run("", "up", "--build", "--wait", target, timeout=900)
    time.sleep(6)
    before = snapshot(run)
    start = time.monotonic()
    time.sleep(10)
    after = snapshot(run)
    elapsed = time.monotonic() - start
    delta = {key: after[key] - value for key, value in before.items()}
    assert all(value >= 0 for value in delta.values())
    print(target, round(elapsed, 2), delta)
    return delta["Connections"]


@pytest.mark.skipif(os.getenv("RUN_IDLE_DB") != "1", reason="격리 Compose 실행 선택 필요")
def test_idle_simulator(run):
    services(run, "")
    try:
        baseline = measure(run, "database")
        observed = measure(run, "simulator")
        assert baseline < 60 and observed < 60
    finally:
        run("", "down", "--volumes", "--rmi", "local", timeout=120)
