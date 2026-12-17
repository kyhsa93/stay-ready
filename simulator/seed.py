"""격리된 시뮬레이션 DB의 가상 입실 예약과 원본을 함께 초기화한다."""

import json
import os
import re
import sys
from datetime import datetime, timedelta, timezone
from random import Random

import pymysql


VERSION = "stayready-1"
SEOUL = timezone(timedelta(hours=9))


def settings(env):
    def count(key, default, low, high):
        raw = env.get(key, default)
        if not re.fullmatch(r"[0-9]+", raw) or not low <= int(raw) <= high:
            raise ValueError(key)
        return int(raw)

    rooms = count("SIM_ROOM_COUNT", "100", 2, 500)
    bookings = count("SIM_RESERVATION_COUNT", "80", 1, rooms - 1)
    properties = count("SIM_PROPERTY_COUNT", "3", 1, 10)
    seed = env.get("SIM_SEED", "stayready")
    if not re.fullmatch(r"[A-Za-z0-9._-]{1,64}", seed):
        raise ValueError("SIM_SEED")
    clock = datetime.fromisoformat(env.get("E2E_CLOCK", "2026-12-16T15:30:00+09:00"))
    if not clock.tzinfo:
        raise ValueError("E2E_CLOCK")
    return properties, rooms, bookings, seed, clock.astimezone(timezone.utc).replace(tzinfo=None)


def populate(db, prop, rooms, bookings, seed, now):
    day = (now + SEOUL.utcoffset(None)).date()
    end = day + timedelta(days=2)
    checkin = datetime(day.year, day.month, day.day, 7)
    prepared = now - timedelta(minutes=30)
    others = [str(1206 + n) for n in range(rooms - 2)]
    Random(f"{seed}:{prop}").shuffle(others)
    available = ["1203", *others, "1205"]
    db.executemany(
        "INSERT INTO mock_room VALUES (%s,%s,%s,'A')",
        [(prop, room, room) for room in available],
    )
    db.executemany(
        "INSERT INTO mock_room_condition VALUES (%s,%s,1,1,0,'staff',1,%s)",
        [(prop, room, now) for room in available],
    )
    rows = [
        (prop, "A" if i == 0 else f"R{i:03}", room)
        for i, room in enumerate(available[:bookings])
    ]
    db.executemany(
        "INSERT INTO mock_reservation VALUES (%s,%s,12,7,'confirmed','A',%s,%s,%s,%s)",
        [(p, r, checkin, day, end, now) for p, r, _ in rows],
    )
    db.executemany(
        "INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin) "
        "VALUES (%s,%s,%s,%s,%s,'import')",
        [(*row, day, end) for row in rows],
    )
    db.executemany(
        "INSERT INTO mock_access_grant VALUES (%s,%s,%s,7,%s,%s,NULL,%s,NULL,1)",
        [(p, f"g-{r}", r, room, f"seed-grant-{r}", prepared) for p, r, room in rows],
    )
    db.executemany(
        "INSERT INTO mock_guest_notice VALUES (%s,%s,%s,7,%s,'initial','succeeded',NULL,%s,%s,1)",
        [(p, f"seed-notice-{r}", r, room, f"n-{r}", prepared) for p, r, room in rows],
    )
    db.executemany(
        "INSERT INTO arrival(property_id,reservation_id,reservation_version,assignment_version,"
        "room_id,required_room_grade,check_in_at,check_in_date,check_out_date,"
        "reservation_status,readiness,priority,last_checked_at,check_generation) "
        "VALUES (%s,%s,12,7,%s,'A',%s,%s,%s,'confirmed','ready','normal',%s,1)",
        [(*row, checkin, day, end, now) for row in rows],
    )
    db.executemany(
        "INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,trigger_kind,"
        "assignment_version,notice_id,requested_at,finished_at,status,verdict) "
        "VALUES (%s,%s,%s,1,'scheduled',7,%s,%s,%s,'completed','ready')",
        [(f"seed-{p}-{r}", p, r, f"n-{r}", now, now) for p, r, _ in rows],
    )
    db.executemany(
        "INSERT INTO condition_observation(check_id,condition_kind,status,observed_at,last_confirmed_at) "
        "VALUES (%s,%s,'met',%s,%s)",
        [(f"seed-{p}-{r}", kind, now, now) for p, r, _ in rows
         for kind in ("reservation", "assignment", "housekeeping", "access", "notice")],
    )


def initialize(env):
    properties, rooms, bookings, seed, now = settings(env)
    config = json.dumps([VERSION, properties, rooms, bookings, seed, now.isoformat()])
    host = env["MYSQL_HOST"]
    port = int(env["MYSQL_PORT"])
    if host != "127.0.0.1" and (host, port) != ("database", 3306):
        raise ValueError("MYSQL_HOST")
    with pymysql.connect(
        host=host, port=port, user=env["MYSQL_USER"], password=env["MYSQL_PWD"],
        database=env["MYSQL_DATABASE"], charset="utf8mb4", connect_timeout=5,
    ) as connection:
        with connection.cursor() as db:
            db.execute("CREATE TABLE IF NOT EXISTS simulation_seed "
                       "(id INT PRIMARY KEY, configuration VARCHAR(512) NOT NULL) ENGINE=InnoDB")
            db.execute("INSERT INTO simulation_seed VALUES (1,%s) ON DUPLICATE KEY UPDATE id=1", (config,))
            if db.rowcount == 0:
                db.execute("SELECT configuration FROM simulation_seed WHERE id=1")
                if db.fetchone()[0] != config:
                    raise ValueError("설정 변경에는 새 격리 DB가 필요합니다")
                return False
            for number in range(1, properties + 1):
                prop = f"p{number}"
                db.execute("INSERT INTO property VALUES (%s,%s,'Asia/Seoul') "
                           "ON DUPLICATE KEY UPDATE property_id=property_id",
                           (prop, f"가상 지점 {number}"))
                db.execute("SELECT time_zone FROM property WHERE property_id=%s", (prop,))
                if db.fetchone()[0] != "Asia/Seoul":
                    raise ValueError("지점 시간대 불일치")
                populate(db, prop, rooms, bookings, seed, now)
        connection.commit()
    return True


if __name__ == "__main__":
    try:
        created = initialize(os.environ)
    except (ValueError, KeyError, OverflowError, pymysql.MySQLError):
        sys.exit("시뮬레이션 초기화 실패. 규모와 시드, 시작 시각 및 DB 설정을 확인하세요.")
    print(VERSION, "초기화 완료" if created else "기존 데이터 유지")
