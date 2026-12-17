"""SC-05 안내 접수 직후 SIGTERM으로 중단하고 같은 저장소에서 복구한다."""

from datetime import datetime, timedelta
import json
import re
from http.client import HTTPConnection
import subprocess
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from test_change_recovery import approve, change_state, proposed_change
from tools.e2e.start import endpoints, ready


def test_sigterm_after_notice_acceptance(env):
    accepted = threading.Event()
    release = threading.Event()
    calls = []
    recovered = set()

    class Proxy(BaseHTTPRequestHandler):
        def relay(self):
            after_exit = release.is_set()
            paths = (
                {
                    "/api/v1/properties/p1/notices?reservationId=A&assignmentVersion=7",
                    "/api/v1/properties/p1/notices?reservationId=A&assignmentVersion=8",
                }
                if self.command == "GET"
                else set()
            )
            if self.path not in paths:
                for row in env.sql(
                    "SELECT operation_key FROM operation WHERE property_id='p1' "
                    "AND reservation_id='A' AND kind='guest-notice'"
                ):
                    key = row["operation_key"]
                    if re.fullmatch(r"[a-zA-Z0-9_-]+", key):
                        base = f"/api/v1/properties/p1/guest-notices/{key}"
                        paths.add(base)
                        if self.command == "PUT":
                            paths.update(
                                f"{base}/retry-attempts/{n}" for n in range(1, 4)
                            )
            target = next((path for path in paths if path == self.path), None)
            if target is None:
                self.send_error(404)
                return
            body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            upstream = HTTPConnection("127.0.0.1", ports["messaging"], timeout=8)
            try:
                upstream.request(
                    self.command,
                    target,
                    body=body,
                    headers={
                        name: self.headers[name]
                        for name in ("Authorization", "Content-Type")
                        if name in self.headers
                    },
                )
                response = upstream.getresponse()
                content = response.read()
            finally:
                upstream.close()
            if 300 <= response.status < 400:
                self.send_error(502)
                return
            if "/guest-notices/" in self.path:
                calls.append((self.command, self.path, response.status))
                if self.command == "PUT" and 200 <= response.status < 300:
                    accepted.set()
                    release.wait(15)
                    return
            if after_exit and self.command == "GET" and response.status == 200:
                url = urlsplit(self.path)
                if url.path == calls[0][1]:
                    receipt = json.loads(content)
                    if receipt["status"] == "succeeded":
                        recovered.add((receipt["id"], receipt["noticeId"]))
                elif url.path == "/api/v1/properties/p1/notices" and parse_qs(
                    url.query
                ) == {"reservationId": ["A"], "assignmentVersion": ["8"]}:
                    for item in json.loads(content)["items"]:
                        if item["roomId"] == "1205" and item["status"] == "succeeded":
                            recovered.add((item["operationKey"], item["noticeId"]))
            self.send_response(response.status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(content)))
            self.end_headers()
            self.wfile.write(content)

        do_GET = do_PUT = relay

    variables = dict(
        env.variables, E2E_CONTROL_ENABLED="1", WORKFLOW_SHUTDOWN_GRACE_MS="250"
    )
    ports = endpoints(variables)
    (jar,) = [
        p
        for p in Path("backend/build/libs").glob("backend-*.jar")
        if not p.name.endswith("-plain.jar")
    ]

    def launch():
        env.process = subprocess.Popen(
            [
                "java",
                "-XX:TieredStopAtLevel=1",
                "-Xmx384m",
                "-jar",
                str(jar),
                "--STAYREADY_SECRET_SOURCE=test",
                "--server.address=127.0.0.1",
                f"--server.port={ports['app']}",
            ],
            env=variables,
            start_new_session=True,
        )
        env.until(lambda: ready(ports.values()), timeout=60)

    with ThreadingHTTPServer(("127.0.0.1", 0), Proxy) as proxy:
        threading.Thread(target=proxy.serve_forever, daemon=True).start()
        simulator = subprocess.Popen(
            [sys.executable, "-B", "-m", "simulator"], env=variables
        )
        try:
            variables["E2E_URLS"] = json.dumps(
                dict(env.urls, messaging=f"http://127.0.0.1:{proxy.server_port}")
            )
            launch()
            change, approval = proposed_change(env)
            assert approve(env, approval).status_code == 201
            assert accepted.wait(15), calls
            env.process.terminate()
            assert env.process.wait(timeout=10) in (143, -15)
            release.set()
            clock = datetime.fromisoformat(variables["E2E_CLOCK"])
            variables["E2E_CLOCK"] = (clock + timedelta(seconds=6)).isoformat()
            launch()
            env.control("app", "drain-runnable-work")
            env.until(lambda: change_state(env, change, "completed"))
            (notice,) = env.sql(
                "SELECT operation_key,notice_id FROM mock_guest_notice "
                "WHERE property_id='p1' AND reservation_id='A' AND assignment_version=8 "
                "AND room_id='1205' AND notice_kind='room-change' AND status='succeeded'"
            )
            key = notice["operation_key"]
            assert calls[0][1] == "/api/v1/properties/p1/guest-notices/" + key
            env.until(lambda: (key, notice["notice_id"]) in recovered)
            env.until(
                lambda: env.sql(
                    "SELECT operation_key FROM operation WHERE operation_key=%s AND status='succeeded'",
                    (key,),
                )
            )
            assert [method for method, _, _ in calls].count("PUT") == 1
            env.until(
                lambda: env.sql(
                    "SELECT COUNT(*) AS total FROM event_outbox "
                    "WHERE producer IN ('readiness','room-change') "
                    "HAVING COUNT(*) > 0 AND COUNT(*) = COUNT(delivered_at) "
                    "AND COUNT(quarantine_reason) = 0"
                )
            )
        finally:
            release.set()
            env.stop()
            simulator.terminate()
            simulator.wait(timeout=10)
            proxy.shutdown()
