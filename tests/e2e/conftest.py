"""Isolated real-HTTP / MySQL acceptance environment."""

import hashlib
import json
import os
import re
import secrets
import shlex
import signal
import socket
import subprocess
import threading
import time
from datetime import datetime
from pathlib import Path

import pymysql
import pytest
import requests
from testcontainers.mysql import MySqlContainer

SCENARIO_CLOCK = datetime.fromisoformat("2026-12-16T15:30:00+09:00")
WIKI = "https://github.com/kyhsa93/stay-ready.wiki.git"
REVISION = "877cdf6409748f4ac9146c06ba8760ca8d188f9e"
DOCUMENT_SHA = "4976fdc9cf0f68fb03ec1ad887ec8d46b885483aca40817f36991e8a862d5696"
SERVICES = ("app", "pms", "housekeeping", "access", "messaging")
ACTORS = (
    "operator",
    "both",
    "empty",
    "evaluator",
    "limited-evaluator",
    "worker",
    *SERVICES[1:],
)


def ddl_file(directory):
    checkout = directory / "wiki"
    subprocess.run(["git", "clone", "--quiet", WIKI, str(checkout)], check=True)
    document = subprocess.check_output(
        ["git", "-C", str(checkout), "show", f"{REVISION}:Database-DDL.md"]
    )
    if hashlib.sha256(document).hexdigest() != DOCUMENT_SHA:
        raise ValueError("Unexpected DDL document digest")
    blocks = re.findall(r"^```sql\n(.*?)^```$", document.decode(), re.M | re.S)
    if len(blocks) != 1:
        raise ValueError("Expected one complete SQL block")
    blocks[0] += "\n" + (Path(__file__).resolve().parents[2] / "database/arrival-index.sql").read_text()
    blocks[0] += "\n" + (Path(__file__).resolve().parents[2] / "database/notification-index.sql").read_text()
    retry_schema = Path(__file__).resolve().parents[2] / "contracts/events/inbox-retry.sql"
    blocks[0] += "\n" + retry_schema.read_text()
    blocks[0] += "\n" + (Path(__file__).resolve().parents[2] / "database/queue-indexes.sql").read_text()
    path = directory / "mvp.sql"
    migration = Path(__file__).resolve().parents[2] / "contracts/events/outbox-quarantine.sql"
    pending = Path(__file__).resolve().parents[2] / "database/pending.sql"
    path.write_text(blocks[0] + "\n" + migration.read_text() + "\n" + pending.read_text())
    return path


@pytest.fixture(scope="session")
def mysql_server(tmp_path_factory):
    path = ddl_file(tmp_path_factory.mktemp("e2e-schema"))
    password = secrets.token_hex(18)
    with MySqlContainer(
        "mysql:26.10.0.1", username="root", password=password, dbname="bootstrap"
    ).with_volume_mapping(str(path), "/tmp/mvp.sql", "ro") as mysql:
        yield mysql, password


def db_sql(config, statement, params=()):
    with pymysql.connect(
        **config,
        init_command=f"SET SESSION timestamp={int(SCENARIO_CLOCK.timestamp())}",
        autocommit=True,
        charset="utf8mb4",
        cursorclass=pymysql.cursors.DictCursor,
    ) as conn:
        with conn.cursor() as cursor:
            cursor.execute(statement, params if params else None)
            return list(cursor.fetchall()) if cursor.description else []


def until(check, timeout=15):
    deadline = time.monotonic() + timeout
    while True:
        result = check()
        if result:
            return result
        if time.monotonic() >= deadline:
            raise AssertionError(f"Timed out waiting for {check}")
        time.sleep(0.1)


class Environment:
    def __init__(self, config):
        self.config = config
        self.process = None
        self.start_lock = threading.Lock()
        self.tokens = {actor: secrets.token_urlsafe(24) for actor in ACTORS}
        sockets = []
        try:
            self.urls = {}
            for service in SERVICES:
                sock = socket.socket()
                sockets.append(sock)
                sock.bind(("127.0.0.1", 0))
                self.urls[service] = f"http://127.0.0.1:{sock.getsockname()[1]}"
        finally:
            for sock in sockets:
                sock.close()
        self.variables = dict(
            os.environ,
            MYSQL_HOST=config["host"],
            MYSQL_PORT=str(config["port"]),
            MYSQL_DATABASE=config["database"],
            MYSQL_USER=config["user"],
            MYSQL_PWD=config["password"],
            E2E_CLOCK=SCENARIO_CLOCK.isoformat(),
            E2E_URLS=json.dumps(self.urls),
            E2E_TOKENS=json.dumps(self.tokens),
        )

    def sql(self, statement, params=()):
        return db_sql(self.config, statement, params)

    def snapshot(self, *tables):
        result = {}
        with pymysql.connect(
            **self.config, cursorclass=pymysql.cursors.DictCursor
        ) as conn:
            with conn.cursor() as cursor:
                cursor.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ")
                cursor.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY")
                for table in tables:
                    if not re.fullmatch(r"[a-z_]+", table):
                        raise ValueError(table)
                    cursor.execute(f"SELECT * FROM `{table}`")
                    result[table] = sorted(
                        cursor.fetchall(), key=lambda row: repr(tuple(row.values()))
                    )
        return result

    until = staticmethod(until)

    def start(self):
        with self.start_lock:
            self._start_locked()

    def _start_locked(self):
        cmd = os.environ.get("E2E_START_COMMAND")
        if not cmd or self.process is not None:
            return
        self.process = subprocess.Popen(
            shlex.split(cmd), env=self.variables, start_new_session=True
        )

        def responsive():
            if self.process.poll() is not None:
                raise RuntimeError("E2E service launcher exited before readiness")
            for url in self.urls.values():
                try:
                    with socket.create_connection(
                        ("127.0.0.1", int(url.rsplit(":", 1)[1])), timeout=0.2
                    ):
                        pass
                except OSError:
                    return False
            return True

        until(responsive, timeout=90)

    def request(
        self, service, method, path, *, actor="operator", headers=None, **kwargs
    ):
        self.start()
        auth = (
            {}
            if actor == "unauthorized"
            else {
                "Authorization": "Bearer "
                + ("invalid" if actor == "invalid" else self.tokens[actor])
            }
        )
        return requests.request(
            method,
            self.urls[service] + path,
            headers={**auth, **(headers or {})},
            timeout=8,
            allow_redirects=False,
            **kwargs,
        )

    def control(self, service, action, **details):
        self.start()
        cmd = os.environ.get("E2E_CONTROL_COMMAND")
        if not cmd:
            raise RuntimeError(
                "E2E_CONTROL_COMMAND is required for controlled scheduling/fault cases"
            )
        reply = subprocess.run(
            shlex.split(cmd),
            env=self.variables,
            check=True,
            capture_output=True,
            timeout=20,
            text=True,
            input=json.dumps(dict(service=service, action=action, details=details)),
        )
        return json.loads(reply.stdout) if reply.stdout.strip() else None

    def stop(self):
        if self.process is not None and self.process.poll() is None:
            os.killpg(self.process.pid, signal.SIGTERM)
            try:
                self.process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                os.killpg(self.process.pid, signal.SIGKILL)
                self.process.wait()


@pytest.fixture
def env(mysql_server):
    mysql, password = mysql_server
    admin = dict(
        host=mysql.get_container_host_ip(),
        port=int(mysql.get_exposed_port(3306)),
        user="root",
        password=password,
    )
    name = "case_" + secrets.token_hex(10)
    db_sql(
        admin,
        f"CREATE DATABASE `{name}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin",
    )
    environment = Environment(dict(admin, database=name))
    try:
        status, output = mysql.get_wrapped_container().exec_run(
            ["sh", "-c", 'exec mysql -uroot "$1" < /tmp/mvp.sql', "e2e", name],
            environment={"MYSQL_PWD": password},
        )
        assert status == 0, output.decode()
        environment.sql(
            "INSERT INTO property VALUES ('p1','서울','Asia/Seoul'),('p2','부산','Asia/Seoul')"
        )
        yield environment
    finally:
        environment.stop()
        db_sql(admin, f"DROP DATABASE `{name}`")
