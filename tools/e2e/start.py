import json
import os
import signal
import socket
import subprocess
import threading
import time
from urllib.parse import urlsplit

SERVICES = {"app", "pms", "housekeeping", "access", "messaging"}


def endpoints(env):
    urls = json.loads(env["E2E_URLS"])
    if set(urls) != SERVICES:
        raise ValueError("다섯 서비스 주소가 필요합니다")
    ports = {}
    for name, url in urls.items():
        port = urlsplit(url).port
        if not port or url != f"http://127.0.0.1:{port}" or port in ports.values():
            raise ValueError("서로 다른 루프백 주소가 필요합니다")
        ports[name] = port
    return ports


def ready(ports):
    for port in ports:
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.2):
                pass
        except OSError:
            return False
    return True


def stop(children):
    for child in children:
        if child.poll() is None:
            child.terminate()
    deadline = time.monotonic() + 6
    for child in children:
        try:
            child.wait(timeout=max(0, deadline - time.monotonic()))
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait()


def supervise(commands, env, timeout=80):
    ports = endpoints(env)
    shutdown = threading.Event()
    previous = {
        sig: signal.signal(sig, lambda *_: shutdown.set())
        for sig in (signal.SIGTERM, signal.SIGINT)
    }
    children = []
    try:
        for command in commands:
            children.append(subprocess.Popen(command, env=env))
        deadline = time.monotonic() + timeout
        started = False
        while not shutdown.wait(0.1):
            if any(child.poll() is not None for child in children):
                raise RuntimeError("서비스 프로세스가 종료됐습니다")
            if not started:
                started = ready(ports.values())
                if not started and time.monotonic() >= deadline:
                    raise TimeoutError("서비스 준비 시간이 초과됐습니다")
    finally:
        stop(children)
        for sig, handler in previous.items():
            signal.signal(sig, handler)


if __name__ == "__main__":
    import shlex
    import sys

    if len(sys.argv) < 2:
        raise SystemExit("실행할 명령을 지정하세요")
    supervise([shlex.split(arg) for arg in sys.argv[1:]], os.environ)
