"""SC-11·36·41 로컬 시크릿 기동 경계. 전용 Compose 프로젝트만 사용한다."""

import json
import os
import re
import subprocess
import time
import uuid
from pathlib import Path

import pytest
import requests


@pytest.fixture
def compose():
    project = "sr345-" + uuid.uuid4().hex[:12]
    settings = {k: os.environ[k] for k in ("HOME", "PATH", "DOCKER_HOST") if k in os.environ}
    settings.update(
        BACKEND_PORT="0", FRONTEND_PORT="0", STAYREADY_DB_PASSWORD="mock-db-" + project,
        STAYREADY_OPERATOR_TOKEN="mock-api-" + project,
    )

    def run(*args, timeout=60):
        result = subprocess.run(
            ["docker", "compose", "--env-file", "/dev/null", "-f", "compose.yaml", "-p", project, *args],
            cwd=Path(__file__).resolve().parents[1], env=settings,
            stdout=subprocess.PIPE, text=True, timeout=timeout, check=True,
        )
        return result.stdout.strip()

    return run, settings


def configuration(run):
    services = json.loads(run("config", "--format", "json"))["services"]
    backend = services["backend"]
    config = backend["environment"]
    assert "localstack" in services
    assert not services["localstack"].get("ports")
    assert config["STAYREADY_SECRET_SOURCE"] == "localstack"
    assert config["AWS_REGION"] and config["STAYREADY_SECRET_ID"]
    assert not {"MYSQL_PWD", "E2E_TOKENS"}.intersection(config)
    assert backend["depends_on"]["database"]["condition"] == "service_healthy"
    assert backend["depends_on"]["localstack"]["restart"] is True
    assert "secret-init" not in services
    assert sum(service.get("image") == services["localstack"]["image"] for service in services.values()) == 1
    assert any(volume["target"] == "/etc/localstack/init/ready.d/local_secret.py" and volume["read_only"]
               for volume in services["localstack"]["volumes"])
    for name in ("backend", "simulator"):
        assert services[name]["depends_on"]["localstack"]["condition"] == "service_healthy"
    return config


def test_local_only(compose):
    run, settings = compose
    config = configuration(run)
    settings.update(AWS_ACCESS_KEY_ID="fake-host-key", AWS_SECRET_ACCESS_KEY="fake-host-secret",
                    AWS_ENDPOINT_URL="http://invalid.invalid", AWS_PROFILE="fake-host-profile")
    assert configuration(run) == config
    assert not any(value in run("config", "--format", "json") for key, value in settings.items()
                   if key.startswith("AWS_"))


DENIED = """
from http.server import HTTPServer, BaseHTTPRequestHandler
class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        print("fake-403-sent", flush=True)
        self.send_response(403)
        self.send_header('Content-Type', 'application/x-amz-json-1.1')
        self.send_header('x-amzn-ErrorType', 'AccessDeniedException')
        self.end_headers()
        self.wfile.write(b'{"__type":"AccessDeniedException","message":"mock-denied-private"}')
HTTPServer(('0.0.0.0',4566),Handler).serve_forever()
"""


@pytest.mark.skipif(os.getenv("RUN_LOCAL_SECRETS") != "1", reason="격리 Compose 실행 선택 필요")
def test_boot_rotation_and_fail_closed(compose):
    run, settings = compose
    config = configuration(run)
    password = settings["STAYREADY_DB_PASSWORD"]
    old = settings["STAYREADY_OPERATOR_TOKEN"]
    new = old + "-rotated"
    private = (password, old, new, "mock-denied-private")

    def clean(text):
        if any(value in text for value in private):
            pytest.fail("로그 또는 응답에 모의 민감값 노출")

    def properties(service, token=None):
        port = 8080 if service == "backend" else 3000
        address = run("port", service, str(port))
        assert address.startswith("127.0.0.1:")
        with requests.Session() as session:
            session.trust_env = False
            response = session.get(
                f"http://{address}/api/v1/properties", timeout=5, allow_redirects=False,
                headers={"Authorization": f"Bearer {token}"} if token else {},
            )
        clean(response.text)
        return response

    def sql(statement):
        return run("exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                   "test", statement)

    def secret(*args):
        run("exec", "-T", "localstack", "awslocal", "secretsmanager", *args,
            "--region", config["AWS_REGION"], "--secret-id", config["STAYREADY_SECRET_ID"])

    def rejected():
        run("restart", "--no-deps", "backend")
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline:
            state = json.loads(run("ps", "-a", "--format", "json", "backend"))
            assert state.get("Health") != "healthy"
            if state["State"] == "exited":
                assert int(state["ExitCode"]) != 0
                clean(run("logs", "backend"))
                return
            time.sleep(0.5)
        pytest.fail("시크릿 조회 실패 후 서버가 종료되지 않음")

    def lookups():
        return run("logs", "localstack").lower().count("secretsmanager.getsecretvalue")

    denied = None
    try:
        run("up", "--build", "--wait", "--wait-timeout", "180", timeout=1200)
        count = lookups()
        assert count >= 1
        assert {item["name"] for item in properties("frontend").json()["items"]} == {"서울", "부산"}
        assert properties("backend").status_code == 401
        assert properties("backend", old).status_code == 200
        assert lookups() == count
        sql("CREATE TABLE tc345 (n INT); INSERT INTO tc345 VALUES (345)")
        run("restart", "--no-deps", "localstack")
        run("up", "--no-deps", "--no-recreate", "--wait", "localstack", timeout=120)
        count = lookups()
        assert properties("backend", old).status_code == 200
        assert lookups() == count
        run("restart", "--no-deps", "backend")
        run("up", "--no-deps", "--no-recreate", "--wait", "backend", timeout=120)
        assert lookups() == count + 1
        assert sql("SELECT n FROM tc345") == "345"
        assert {item["name"] for item in properties("frontend").json()["items"]} == {"서울", "부산"}
        settings["STAYREADY_OPERATOR_TOKEN"] = new
        run("up", "--wait", "--wait-timeout", "180", timeout=240)
        assert properties("frontend").status_code == 200
        assert properties("backend", old).status_code == 401
        assert properties("backend", new).status_code == 200
        assert sql("SELECT n FROM tc345") == "345"
        settings["STAYREADY_OPERATOR_TOKEN"] = old
        run("down")
        run("up", "--wait", "--wait-timeout", "180", timeout=240)
        assert sql("SELECT n FROM tc345") == "345"
        assert properties("frontend").status_code == 200
        services = json.loads(run("config", "--format", "json"))["services"]
        tokens = json.loads(services["localstack"]["environment"]["SIM_TOKENS"])
        secret("put-secret-value", "--secret-string",
               json.dumps({"dbPassword": password, "tokens": dict(tokens, both=new)}))
        assert properties("backend", new).status_code == 401
        assert properties("backend", old).status_code == 200
        count = lookups()
        run("restart", "--no-deps", "backend")
        run("up", "--no-deps", "--no-recreate", "--wait", "backend")
        assert properties("backend", new).status_code == 200
        assert properties("backend", old).status_code == 401
        assert lookups() == count + 1
        clean(run("logs", "backend", "frontend"))
        for bad in (json.dumps({"dbPassword": password}), '{"dbPassword":"' + password):
            secret("put-secret-value", "--secret-string", bad)
            rejected()
        secret("delete-secret", "--force-delete-without-recovery")
        rejected()
        run("stop", "localstack")
        rejected()
        denied = run("run", "--detach", "--use-aliases", "--no-deps", "--entrypoint", "python3",
                     "localstack", "-c", DENIED)
        time.sleep(2)
        rejected()
        output = subprocess.check_output(["docker", "logs", denied], env=settings, text=True)
        assert output.count("fake-403-sent") == 1
    finally:
        if denied:
            subprocess.run(["docker", "rm", "-f", denied], env=settings, check=False)
        run("down", "--volumes", "--rmi", "local", "--remove-orphans", timeout=120)


def test_localstack_health_probe(compose):
    run, _ = compose
    probe = json.loads(run("config", "--format", "json"))["services"]["localstack"]["healthcheck"]
    command = " ".join(probe["test"])
    assert "/_localstack/health" in command
    assert "/_localstack/init/ready" in command
    assert "local_secret.py" in command and "SUCCESSFUL" in command
    assert "awslocal" not in command


@pytest.mark.skipif(os.getenv("RUN_LOCAL_SECRETS") != "1", reason="격리 Compose 실행 선택 필요")
def test_once_per_process(compose):
    run, settings = compose

    def calls():
        lines = run("logs", "--no-log-prefix", "--no-color", "localstack")
        return re.findall(r"AWS secretsmanager\.(\w+) =>", lines)

    try:
        run("up", "--wait", "database", "localstack", timeout=240)
        expected = ["GetSecretValue", "CreateSecret"]
        assert calls() == expected
        for restart in (False, True):
            if restart:
                run("restart", "--no-deps", "backend")
            run("up", "--no-deps", "--no-recreate", "--wait", "backend", timeout=1200)
            expected.append("GetSecretValue")
            assert calls() == expected
            time.sleep(60)
            assert calls() == expected
            address = run("port", "backend", "8080")
            assert address.startswith("127.0.0.1:")
            with requests.Session() as session:
                session.trust_env = False
                session.headers["Authorization"] = "Bearer " + settings["STAYREADY_OPERATOR_TOKEN"]
                deadline = time.monotonic() + 60
                while time.monotonic() < deadline:
                    result = session.get(f"http://{address}/api/v1/properties",
                                         timeout=5, allow_redirects=False)
                    assert result.status_code == 200
                    time.sleep(2)
            assert calls() == expected
    finally:
        run("down", "--volumes", "--rmi", "local", "--remove-orphans", timeout=120)


@pytest.mark.skipif(os.getenv("RUN_LOCAL_SECRETS") != "1", reason="격리 Compose 실행 선택 필요")
def test_failed_hook_blocks_backend(compose, tmp_path):
    run, _ = compose
    configuration(run)
    override = tmp_path / "failed-hook.json"
    override.write_text(json.dumps({"services": {"localstack": {
        "environment": {"SIM_TOKENS": "invalid-json"},
        "healthcheck": {"interval": "2s", "retries": 8, "start_period": "15s"},
    }}}))

    def failed(*args, **kwargs):
        return run("-f", str(override), *args, **kwargs)

    try:
        with pytest.raises(subprocess.CalledProcessError):
            failed("up", "--wait", "backend", timeout=300)
        assert json.loads(failed("ps", "-a", "--format", "json", "localstack"))["Health"] == "unhealthy"
        ready = json.loads(failed("exec", "-T", "localstack", "curl", "-fsS",
                                  "http://127.0.0.1:4566/_localstack/init/ready"))
        assert ready["completed"]
        assert any(script["name"] == "local_secret.py" and script["state"] == "ERROR"
                   for script in ready["scripts"])
        for name in ("backend", "simulator"):
            assert json.loads(failed("ps", "-a", "--format", "json", name))["State"] == "created"
    finally:
        failed("down", "--volumes", "--rmi", "local", "--remove-orphans", timeout=120)
