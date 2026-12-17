import json
import re
from contextlib import ExitStack, contextmanager
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from random import Random
from threading import Thread
from urllib.parse import urlsplit

import pymysql

from .access import grants, prepare, revoke
from .chaos import Chaos
from .commands import command
from .control import Control
from .generator import clock_origin
from .messaging import notices, send_notice
from .housekeeping import alert, condition
from .outbox import Delivery
from .paging import Snapshots
from .pms import arrivals, assign, available_rooms, reservation

SERVICES = ("pms", "housekeeping", "access", "messaging")


PORTS = dict(zip(SERVICES, range(8101, 8105), strict=True))


def endpoints(env):
    urls = json.loads(env["E2E_URLS"])
    mode = env.get("SIM_NETWORK", "local")
    if mode == "compose":
        expected = {name: f"http://simulator:{port}" for name, port in PORTS.items()}
        expected["app"] = "http://backend:8080"
        if urls != expected or (env["MYSQL_HOST"], env["MYSQL_PORT"]) != ("database", "3306"):
            raise ValueError("Compose 내부 서비스 주소와 포트를 확인하세요")
        return urls, "0.0.0.0"
    if mode != "local" or not isinstance(urls, dict) or set(urls) != {"app", *SERVICES}:
        raise ValueError("모의 서비스 구성 오류")
    for value in urls.values():
        if not re.fullmatch(r"http://127[.]0[.]0[.]1:[0-9]{1,5}", value) or not urlsplit(value).port:
            raise ValueError("모의 주소는 로컬 HTTP 주소여야 합니다")
    return urls, "127.0.0.1"


class Runtime:
    def __init__(self, env):
        self.urls, self.bind_host = endpoints(env)
        self.tokens = json.loads(env["E2E_TOKENS"])
        values = list(self.tokens.values())
        if (
            not {"worker", *SERVICES}.issubset(self.tokens)
            or any(not isinstance(t, str) or not t.strip() for t in values)
            or len(set(values)) != len(values)
        ):
            raise ValueError("역할별 토큰은 고유한 문자열이어야 합니다")
        self.start = datetime.fromisoformat(env["E2E_CLOCK"])
        if self.start.utcoffset() is None:
            raise ValueError("시각에 UTC 오프셋이 필요합니다")
        if env.get("SIM_NETWORK") == "compose":
            self.origin = clock_origin(env)
            count = env.get("SIM_PROPERTY_COUNT", "3")
            if not re.fullmatch("[0-9]+", count) or not 1 <= int(count) <= 10:
                raise ValueError("SIM_PROPERTY_COUNT")
            self.properties = frozenset(f"p{i}" for i in range(1, int(count) + 1))
        else:
            self.origin = None
            self.properties = frozenset(
                json.loads(env.get("SIM_PROPERTIES", '["p1","p2"]'))
            )
        self.seed = env.get("SIM_SEED", "stayready")
        self.chaos = Chaos(env if env.get("SIM_NETWORK") == "compose" else {})
        self.command_failures = {}
        self.controls = (
            {s: Control(s) for s in SERVICES}
            if env.get("E2E_CONTROL_ENABLED") == "1"
            else {}
        )
        self.effects = {
            "assignment-changes": assign,
            "access-revocations": revoke,
            "access-grants": prepare,
            "guest-notices": send_notice,
            "housekeeping-alerts": alert,
        }
        self.delivery = Delivery(self)
        self.snapshots = {name: Snapshots() for name in SERVICES}
        self.random = {name: Random(f"{self.seed}:{name}") for name in SERVICES}
        self.db = dict(
            host=env["MYSQL_HOST"],
            port=int(env["MYSQL_PORT"]),
            user=env["MYSQL_USER"],
            password=env["MYSQL_PWD"],
            database=env["MYSQL_DATABASE"],
            charset="utf8mb4",
            cursorclass=pymysql.cursors.DictCursor,
            connect_timeout=3,
        )

    @property
    def clock(self):
        if self.origin is None:
            return self.start
        return self.start + (datetime.now(timezone.utc) - self.origin)

    def observation_time(self, stored):
        if self.origin is None:
            return stored.replace(tzinfo=timezone.utc)
        return self.clock

    @contextmanager
    def transaction(self):
        with pymysql.connect(**self.db) as conn:
            with conn.cursor() as cursor:
                cursor.execute("SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED")
                cursor.execute("SET SESSION time_zone = '+00:00'")
                cursor.execute(
                    "SET SESSION timestamp = %s", (self.clock.timestamp(),)
                )
                yield cursor
            conn.commit()


def error(status, code, message):
    return status, {"code": code, "message": message}, {}


def dispatch(runtime, service, request):
    if (
        service == "messaging"
        and request.command == "GET"
        and request.resource == "notices"
    ):
        return notices(runtime, request)
    if (
        service == "access"
        and request.command == "GET"
        and request.resource == "grants"
    ):
        return grants(runtime, request)
    if service == "housekeeping" and request.command == "GET":
        match = re.fullmatch(r"rooms/([^/]+)/condition", request.resource)
        if match:
            return condition(runtime, request.property_id, match[1])
    if service == "pms" and request.command == "GET":
        if request.resource == "reservations":
            return arrivals(runtime, request)
        if request.resource == "available-rooms":
            return available_rooms(runtime, request)
        match = re.fullmatch(r"reservations/([^/]+)", request.resource)
        if match:
            return reservation(runtime, request.property_id, match[1])
    return command(runtime, service, request) or error(
        404, "resource-not-found", "요청한 리소스가 없습니다"
    )


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def route(self):
        runtime = self.server.runtime
        auth = self.headers.get_all("Authorization", [])
        token = (
            auth[0].removeprefix("Bearer ")
            if len(auth) == 1 and auth[0].startswith("Bearer ")
            else None
        )
        if token not in runtime.tokens.values():
            return error(401, "authentication-required", "인증이 필요합니다")
        if token != runtime.tokens["worker"]:
            return error(403, "access-denied", "서비스 접근을 거부했습니다")
        if self.command == "GET" and self.path == "/__ready":
            with runtime.transaction() as cursor:
                cursor.execute("SELECT 1 FROM property LIMIT 1")
                if not cursor.fetchone():
                    return error(503, "not-ready", "지점이 없습니다")
            return 200, {"service": self.server.service}, {}
        control = runtime.controls.get(self.server.service)
        if self.command == "POST":
            if self.path == "/__control" and control:
                return control.handle(runtime, self)
            return error(404, "not-found", "제어 경로가 없습니다")
        match = re.fullmatch(
            r"/api/v1/properties/([^/]+)/(.+)", urlsplit(self.path).path
        )
        if not match:
            return error(404, "not-found", "경로를 확인하세요")
        self.property_id, self.resource = match.groups()
        if self.property_id not in runtime.properties:
            return error(403, "access-denied", "지점 접근을 거부했습니다")
        if control:
            return control.dispatch(runtime, self)
        return self.server.dispatch(runtime, self.server.service, self)

    def do_GET(self):
        try:
            status, data, headers = self.route()
        except pymysql.MySQLError:
            status, data, headers = error(
                503, "source-unavailable", "데이터를 확인할 수 없습니다"
            )
        if getattr(self, "drop", False):
            self.close_connection = True
            return
        body = json.dumps(data, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        for name, value in headers.items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(body)

    do_PUT = do_GET
    do_POST = do_GET


@contextmanager
def running(runtime, route=dispatch):
    with runtime.transaction() as cursor:
        cursor.execute("SELECT 1 FROM property LIMIT 1")
    with ExitStack() as stack:
        servers = {}
        for name in SERVICES:
            url = urlsplit(runtime.urls[name])
            server = stack.enter_context(
                ThreadingHTTPServer((runtime.bind_host, url.port), Handler)
            )
            server.runtime = runtime
            server.service = name
            server.dispatch = route
            servers[name] = server
        for server in servers.values():
            thread = Thread(target=server.serve_forever, args=(0.05,))
            thread.start()
            stack.callback(thread.join)
            stack.callback(server.shutdown)
        stack.callback(runtime.chaos.finish)
        stack.enter_context(runtime.delivery.running())
        for control in runtime.controls.values():
            stack.callback(control.close)
        yield servers
