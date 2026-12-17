"""SC-11·13·39 격리 지점 수와 운영자의 조회 범위."""

import json
import os
from urllib.request import ProxyHandler, build_opener

import pytest

from tests.compose_startup import run, services


@pytest.mark.skipif(os.getenv("RUN_PROPERTY_SCOPE") != "1", reason="격리 Compose 실행 선택 필요")
@pytest.mark.parametrize("count", [1, 2, 3])
def test_scope(run, count):
    mode = "demo"
    services(run, mode)

    def compose(*args, **kwargs):
        return run(mode, *args, bad={"SIM_PROPERTY_COUNT": str(count)}, **kwargs).stdout.strip()

    try:
        compose("up", "--build", "--wait", "frontend", timeout=900)
        ids = compose("exec", "-T", "database", "sh", "-c",
                      'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                      "test", "SELECT property_id FROM property ORDER BY property_id").splitlines()
        assert ids == [f"p{i}" for i in range(1, count + 1)]
        address = compose("port", "frontend", "3000")
        assert address.startswith("127.0.0.1:")
        with build_opener(ProxyHandler({})).open(f"http://{address}/api/v1/properties", timeout=10) as response:
            page = json.load(response)
        assert [item["id"] for item in page["items"]] == ids[:2]
        assert page["nextCursor"] is None
    finally:
        compose("down", "--volumes", "--rmi", "local", timeout=120)
