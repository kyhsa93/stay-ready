"""SC-36·37·41 모의 네트워크와 자격 경계."""

import json
from email.message import Message
from types import SimpleNamespace

import pytest

from simulator.runtime import Handler, Runtime, SERVICES


def settings(compose=True, **overrides):
    host = "simulator" if compose else "127.0.0.1"
    urls = {name: f"http://{host}:{port}" for port, name in enumerate(SERVICES, 8101)}
    urls["app"] = "http://backend:8080" if compose else "http://127.0.0.1:18080"
    urls.update(overrides)
    actors = ("worker", "operator", *SERVICES)
    env = dict(
        MYSQL_HOST="database" if compose else "127.0.0.1",
        MYSQL_PORT="3306" if compose else "13306",
        MYSQL_DATABASE="sample",
        MYSQL_USER="sample",
        MYSQL_PWD="sample",
        E2E_CLOCK="2026-12-16T15:30:00+09:00",
        E2E_URLS=json.dumps(urls),
        E2E_TOKENS=json.dumps({actor: f"mock-{actor}" for actor in actors}),
    )
    if compose:
        env["SIM_NETWORK"] = "compose"
    return env


@pytest.mark.parametrize("compose", [False, True])
def test_allowed_services_and_credentials(compose):
    env = settings(compose)
    runtime = Runtime(env)
    assert runtime.urls == json.loads(env["E2E_URLS"])
    assert runtime.db["host"] == env["MYSQL_HOST"]
    assert runtime.db["port"] == int(env["MYSQL_PORT"])
    for service in SERVICES:
        for actor in ("operator", *SERVICES):
            headers = Message()
            headers["Authorization"] = "Bearer " + runtime.tokens[actor]
            request = SimpleNamespace(
                headers=headers,
                server=SimpleNamespace(runtime=runtime, service=service),
                command="GET",
                path="/api/v1/properties/p1/probe",
            )
            assert Handler.route(request)[0] == 403


@pytest.mark.parametrize("service,url", [
    ("app", "http://backend:8081"),
    ("app", "http://backend.invalid:8080"),
    ("app", "http://guest@backend:8080"),
    ("app", "http://backend:8080/other"),
    ("app", "http://127.0.0.1:8080"),
    ("pms", "http://simulator:8102"),
    ("housekeeping", "http://simulator.invalid:8102"),
    ("access", "https://simulator:8103"),
    ("messaging", "http://127.0.0.1:8104"),
])
def test_compose_rejects_other_endpoints(service, url):
    with pytest.raises(ValueError):
        Runtime(settings(**{service: url}))


@pytest.mark.parametrize("field,value", [
    ("MYSQL_HOST", "database.invalid"),
    ("MYSQL_PORT", "3307"),
    ("SIM_NETWORK", "unknown"),
])
def test_rejects_invalid_boundary(field, value):
    with pytest.raises(ValueError):
        Runtime({**settings(), field: value})


def test_local_rejects_compose_webhook():
    with pytest.raises(ValueError):
        Runtime(settings(False, app="http://backend:8080"))
