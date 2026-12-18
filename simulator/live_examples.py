import logging
from datetime import datetime, timedelta

import pymysql

from .outbox import enqueue

BASE = {"p1": ("1203", "1205", "1207"), "p2": ("801", "802")}
EXTRA = {"p1": range(1301, 1318), "p2": range(901, 919)}


def expand(db):
    db.execute("SELECT property_id,name,time_zone FROM property ORDER BY property_id")
    if db.fetchall() != (("p1", "서울", "Asia/Seoul"), ("p2", "부산", "Asia/Seoul")):
        return
    db.execute("SELECT COUNT(*) FROM arrival")
    if db.fetchone()[0] != 5:
        return
    for table, count in (("mock_room", 6), ("mock_room_condition", 6), ("mock_reservation", 5)):
        db.execute(f"SELECT COUNT(*) FROM {table}")
        if db.fetchone()[0] != count:
            return
    db.execute("""SELECT r.property_id,r.room_id FROM mock_room r
                  JOIN mock_room_condition c USING(property_id,room_id) WHERE r.grade='A'""")
    rooms = {(p, room) for p, group in BASE.items() for room in group}
    if set(db.fetchall()) != rooms | {("p1", "1209")}:
        return
    db.execute("""SELECT a.property_id,a.reservation_id FROM arrival a
                  JOIN mock_reservation m USING(property_id,reservation_id,check_in_date)
                  JOIN mock_guest_notice n USING(property_id,reservation_id)
                  JOIN mock_access_grant g USING(property_id,reservation_id)
                  WHERE n.operation_key=CONCAT('seed-notice-',a.reservation_id)
                  AND g.prepare_key=CONCAT('seed-grant-',a.reservation_id)
                  AND a.check_in_date=DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR)""")
    if set(db.fetchall()) != {(p, "SAMPLE-" + room) for p, room in rooms}:
        return
    db.execute("SELECT UTC_TIMESTAMP(6)")
    now = db.fetchone()[0]
    db.execute("SAVEPOINT extra_examples")
    try:
        for prop, numbers in EXTRA.items():
            for i, number in enumerate(numbers):
                add(db, prop, str(number), i, now)
    except pymysql.IntegrityError as exc:
        if exc.args[0] != 1062:
            raise
        db.execute("ROLLBACK TO SAVEPOINT extra_examples")
        logging.warning("추가 예제 키가 기존 데이터와 충돌해 등록을 건너뜁니다")


def add(db, prop, room, index, now):
    day = (now + timedelta(hours=9)).date()
    end = day + timedelta(days=1 + index % 3)
    check_in = datetime.combine(day, datetime.min.time()) + timedelta(hours=6, minutes=15 * index)
    rid = "SAMPLE-" + room
    clean = index % 3 != 0
    verdict = "ready" if clean else "not-ready"
    db.execute("INSERT INTO mock_room VALUES (%s,%s,%s,'B')", (prop, room, room))
    db.execute("INSERT INTO mock_room_condition VALUES (%s,%s,%s,1,0,'staff',1,%s)", (prop, room, clean, now))
    db.execute("INSERT INTO mock_reservation VALUES (%s,%s,1,1,'confirmed','B',%s,%s,%s,%s)",
               (prop, rid, check_in, day, end, now))
    db.execute("INSERT INTO mock_assignment(property_id,reservation_id,room_id,starts_on,ends_on,origin) "
               "VALUES (%s,%s,%s,%s,%s,'import')", (prop, rid, room, day, end))
    db.execute("INSERT INTO mock_access_grant VALUES (%s,%s,%s,1,%s,%s,NULL,%s,NULL,1)",
               (prop, "g-" + rid, rid, room, "live-grant-" + rid, now))
    db.execute("INSERT INTO mock_guest_notice VALUES (%s,%s,%s,1,%s,'initial','succeeded',NULL,%s,%s,1)",
               (prop, "live-notice-" + rid, rid, room, "n-" + rid, now))
    db.execute("INSERT INTO arrival(property_id,reservation_id,reservation_version,assignment_version,"
               "room_id,required_room_grade,check_in_at,check_in_date,check_out_date,"
               "reservation_status,readiness,priority,last_checked_at,check_generation) "
               "VALUES (%s,%s,1,1,%s,'B',%s,%s,%s,'confirmed',%s,%s,%s,1)",
               (prop, rid, room, check_in, day, end, verdict, "normal" if clean else "watch", now))
    check = "live-" + rid
    db.execute("INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,trigger_kind,"
               "assignment_version,notice_id,requested_at,finished_at,status,verdict) "
               "VALUES (%s,%s,%s,1,'scheduled',1,%s,%s,%s,'completed',%s)",
               (check, prop, rid, "n-" + rid, now, now, verdict))
    for kind in ("reservation", "assignment", "housekeeping", "access", "notice"):
        issue = not clean and kind == "housekeeping"
        db.execute("INSERT INTO condition_observation(check_id,condition_kind,status,reason_code,observed_at,last_confirmed_at)"
                   " VALUES (%s,%s,%s,%s,%s,%s)", (check, kind, "unmet" if issue else "met",
                   "cleaning-incomplete" if issue else None, now, now))


def change(runtime, prop):
    with runtime.transaction() as db:
        db.execute("""SELECT c.room_id,c.cleaned,c.inspected,c.out_of_service,c.source_version
                      FROM mock_room_condition c JOIN mock_guest_notice n USING(property_id,room_id)
                      JOIN mock_reservation m USING(property_id,reservation_id)
                      JOIN mock_assignment a USING(property_id,reservation_id,room_id)
                      WHERE c.property_id=%s AND c.room_id IN %s
                      AND m.reservation_id=CONCAT('SAMPLE-',c.room_id)
                      AND n.operation_key=CONCAT('live-notice-',m.reservation_id)
                      AND a.starts_on=m.check_in_date AND a.ends_on=m.check_out_date
                      AND m.check_in_date=DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR)
                      AND m.status='confirmed' AND m.required_grade='B'
                      ORDER BY c.source_version,c.room_id LIMIT 1""",
                   (prop, tuple(map(str, EXTRA[prop]))))
        row = db.fetchone()
        if not row:
            return
        room = row["room_id"]
        version = row["source_version"] + 1
        clean = not row["cleaned"]
        db.execute("UPDATE mock_room_condition SET cleaned=%s,source_version=%s,observed_at=UTC_TIMESTAMP(6) "
                   "WHERE property_id=%s AND room_id=%s AND source_version=%s",
                   (clean, version, prop, room, row["source_version"]))
        if not db.rowcount:
            return
        enqueue(db, dict(producer="housekeeping", eventType="RoomConditionChanged",
                         eventId=f"live-{prop}-{room}-{version}", sourceId=room, sourceVersion=version,
                         schemaVersion=1, propertyId=prop, occurredAt=runtime.clock.isoformat(),
                         data=dict(roomId=room, cleaned=clean, inspected=bool(row["inspected"]),
                                   outOfService=bool(row["out_of_service"]))))


def run(runtime, stop):
    while True:
        for prop in EXTRA:
            if stop.wait(10):
                return
            try:
                change(runtime, prop)
            except pymysql.MySQLError:
                logging.exception("예제 정비 변경 실패")
