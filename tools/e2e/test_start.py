import json
import os
import shlex
import socket
import subprocess
import sys
import time
import unittest
from contextlib import ExitStack

from tools.e2e.start import SERVICES, endpoints, ready, supervise

SERVER = """
import json, os, socket
sockets = []
for url in json.loads(os.environ['E2E_URLS']).values():
    sock = socket.socket()
    sock.bind(('127.0.0.1', int(url.split(':')[-1])))
    sock.listen()
    sockets.append(sock)
while True:
    with sockets[0].accept()[0] as conn:
        if conn.recv(1):
            conn.sendall(os.environ['MYSQL_DATABASE'].encode())
"""


def environment(name):
    with ExitStack() as stack:
        urls = {}
        for service in sorted(SERVICES):
            sock = stack.enter_context(socket.socket())
            sock.bind(("127.0.0.1", 0))
            urls[service] = f"http://127.0.0.1:{sock.getsockname()[1]}"
        return dict(os.environ, E2E_URLS=json.dumps(urls), MYSQL_DATABASE=name)


class ProcessTest(unittest.TestCase):
    def test_isolation(self):
        children = []
        try:
            for name in ("first", "second"):
                env = environment(name)
                ports = endpoints(env)
                process = subprocess.Popen(
                    [sys.executable, "-m", "tools.e2e.start", shlex.join([sys.executable, "-c", SERVER])],
                    env=env,
                )
                children.append((process, ports))
                deadline = time.monotonic() + 5
                while not ready(ports.values()):
                    self.assertLess(time.monotonic(), deadline)
                    time.sleep(0.05)
            for (process, ports), name in zip(children, (b"first", b"second")):
                with socket.create_connection(("127.0.0.1", ports["access"]), 2) as conn:
                    conn.sendall(b"?")
                    self.assertEqual(conn.recv(32), name)
                process.terminate()
                self.assertEqual(process.wait(timeout=9), 0)
                for port in ports.values():
                    self.assertFalse(ready([port]))
        finally:
            for process, _ in children:
                process.terminate()
                process.wait(timeout=9)

    def test_failures(self):
        env = environment("failure")
        command = [sys.executable, "-c", SERVER]
        with self.assertRaises(RuntimeError):
            supervise([command, [sys.executable, "-c", "pass"]], env)
        self.assertFalse(ready(endpoints(env).values()))
        with self.assertRaises(TimeoutError):
            supervise([[sys.executable, "-c", "import time; time.sleep(5)"]], env, 0)
        with self.assertRaises(ValueError):
            endpoints(dict(env, E2E_URLS=env["E2E_URLS"].replace("127.0.0.1", "localhost")))
