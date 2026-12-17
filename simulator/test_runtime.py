import requests
import pytest

from simulator.runtime import SERVICES, Runtime, running


def probe(runtime, service, request):
    with runtime.transaction() as cursor:
        cursor.execute("SELECT DATABASE() db, UNIX_TIMESTAMP() ts")
        return 200, dict(cursor.fetchone(), service=service), {}


def test_runtime(env):
    runtime = Runtime(dict(env.variables, SIM_PROPERTIES='["p1"]', SIM_SEED="52"))
    again = Runtime(dict(env.variables, SIM_SEED="52"))
    with running(runtime, probe):
        for service in SERVICES:
            assert runtime.random[service].random() == again.random[service].random()
            url = env.urls[service] + "/api/v1/properties/p1/probe"
            worker = {"Authorization": "Bearer " + env.tokens["worker"]}
            assert requests.get(url, headers=worker, timeout=2).json() == dict(
                service=service,
                db=env.config["database"],
                ts=int(runtime.clock.timestamp()),
            )
            assert requests.get(url, timeout=2).status_code == 401
            assert (
                requests.get(
                    url.replace("/p1/", "/p2/"), headers=worker, timeout=2
                ).status_code
                == 403
            )
            for actor in ("operator", *SERVICES):
                headers = {"Authorization": "Bearer " + env.tokens[actor]}
                assert requests.put(url, headers=headers, timeout=2).status_code == 403
    with running(again):
        assert requests.get(url, headers=worker, timeout=2).status_code == 404


def test_duplicate_credentials(env):
    with pytest.raises(ValueError):
        Runtime(dict(env.variables, E2E_TOKENS='{"worker":"x","operator":"x"}'))


def test_readiness_credentials_and_shutdown(env):
    runtime = Runtime(env.variables)
    with running(runtime):
        for service in SERVICES:
            url = env.urls[service] + "/__ready"
            assert requests.get(url, timeout=2).status_code == 401
            sender = {"Authorization": "Bearer " + env.tokens[service]}
            assert requests.get(url, headers=sender, timeout=2).status_code == 403
            worker = {"Authorization": "Bearer " + env.tokens["worker"]}
            response = requests.get(url, headers=worker, timeout=2)
            assert response.status_code == 200
            assert response.json() == {"service": service}
    for service in SERVICES:
        with pytest.raises(requests.ConnectionError):
            requests.get(env.urls[service] + "/__ready", timeout=2)
