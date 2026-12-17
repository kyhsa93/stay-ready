import json
import os
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]


@pytest.mark.parametrize("port", ["", "13000"])
def test_operator_entrypoint(port):
    result = subprocess.run(
        ["docker", "compose", "config", "--format", "json"],
        cwd=ROOT,
        env={**os.environ, "FRONTEND_PORT": port, "BACKEND_PORT": ""},
        check=True,
        capture_output=True,
        text=True,
    )
    services = json.loads(result.stdout)["services"]
    backend = services["backend"]
    assert "frontend" not in backend.get("depends_on", {})
    assert "http://127.0.0.1:8080/actuator/health" in backend["healthcheck"]["test"]
    assert "frontend" in services, "Next.js 서비스가 없습니다"
    frontend = services["frontend"]
    for service, host, target in [(backend, "8080", 8080), (frontend, port or "3000", 3000)]:
        assert [(p["host_ip"], p["published"], p["target"]) for p in service["ports"]] == [
            ("127.0.0.1", host, target)
        ]
    assert frontend["environment"]["STAYREADY_API_ORIGIN"] == "http://backend:8080"
    assert not any(k.startswith("NEXT_PUBLIC_STAYREADY_") for k in frontend["environment"])
    build = frontend["build"]
    assert Path(build["context"]).resolve() == ROOT / "frontend"
    assert (ROOT / "frontend" / build["dockerfile"]).is_file()
    assert (ROOT / "frontend/.dockerignore").is_file()
    assert "STAYREADY_OPERATOR_TOKEN" not in build.get("args", {})
