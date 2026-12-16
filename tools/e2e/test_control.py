import json
import subprocess
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

from tools.e2e.test_start import environment


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        data = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path != "/__control" or self.headers["Authorization"] != "Bearer sample":
            self.send_error(403)
            return
        if data["action"] == "fail":
            self.send_error(409)
            return
        self.send_response(200)
        self.end_headers()
        self.wfile.write(json.dumps(data["details"]).encode())


class ControlTest(unittest.TestCase):
    def test_route_and_error(self):
        env = environment("control")
        env["E2E_TOKENS"] = json.dumps({"worker": "sample"})
        urls = json.loads(env["E2E_URLS"])
        with HTTPServer(("127.0.0.1", 0), Handler) as server:
            thread = threading.Thread(target=server.serve_forever)
            thread.start()
            try:
                for service in urls:
                    env["E2E_URLS"] = json.dumps(
                        dict(urls, **{service: f"http://127.0.0.1:{server.server_port}"})
                    )
                    for action in ("read", "fail"):
                        details = {"service": service, "items": [1, None, "조회"]}
                        reply = subprocess.run(
                            [sys.executable, "-B", "-m", "tools.e2e.control"],
                            input=json.dumps(dict(service=service, action=action, details=details)),
                            capture_output=True,
                            text=True,
                            env=env,
                            timeout=4,
                        )
                        if action == "read":
                            self.assertEqual(reply.returncode, 0, reply.stderr)
                            self.assertEqual(json.loads(reply.stdout), details)
                        else:
                            self.assertNotEqual(reply.returncode, 0)
                            self.assertIn("HTTP 409", reply.stderr)
                            self.assertEqual(reply.stdout, "")
            finally:
                server.shutdown()
                thread.join()
