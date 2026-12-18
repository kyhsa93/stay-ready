import logging
from datetime import datetime, timedelta, timezone

import pymysql

from . import access, messaging, pms
from .assignment import lock_assignment
from .commands import OperationConflict
from .outbox import enqueue

BASE = {"p1": ("1203", "1205", "1207"), "p2": ("801", "802")}
EXTRA = {"p1": range(1301, 1318), "p2": range(901, 919)}


def expand(db):
    db.execute("SELECT property_id,name,time_zone FROM property ORDER BY property_id")
    if db.fetchall() != (("p1", "서울", "Asia/Seoul"), ("p2", "부산", "Asia/Seoul")):
        return
    expand_bookings(db)
    ensure_spares(db)


def expand_bookings(db):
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


def ensure_spares(db):
    spares = {(prop, str(numbers.stop)) for prop, numbers in EXTRA.items()}
    expected = {(p, room, "A") for p, group in BASE.items() for room in group}
    expected.add(("p1", "1209", "A"))
    expected.update((p, str(n), "B") for p, numbers in EXTRA.items() for n in numbers)
    db.execute("SELECT property_id,room_id,grade FROM mock_room")
    rooms = set(db.fetchall())
    if not expected <= rooms <= expected | {(p, room, "B") for p, room in spares}:
        return
    db.execute("""SELECT m.property_id,m.reservation_id FROM mock_reservation m
                  JOIN mock_guest_notice n USING(property_id,reservation_id)
                  JOIN arrival a USING(property_id,reservation_id,check_in_date)
                  WHERE n.operation_key=CONCAT(IF(m.required_grade='A','seed-notice-','live-notice-'),m.reservation_id)
                  AND m.check_in_date=DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR)""")
    seeded = set(db.fetchall())
    if not all((p, "SAMPLE-" + room) in seeded for p, room, _ in expected if room != "1209"):
        return
    for prop, room in sorted(spares):
        if (prop, room, "B") not in rooms:
            db.execute("INSERT INTO mock_room VALUES (%s,%s,%s,'B')", (prop, room, room))
            db.execute("INSERT INTO mock_room_condition VALUES (%s,%s,1,1,0,'staff',1,UTC_TIMESTAMP(6))",
                       (prop, room))


def add(db, prop, room, index, now, serial=0):
    day = (now + timedelta(hours=9)).date()
    end = day + timedelta(days=1 + index % 3)
    check_in = datetime.combine(day, datetime.min.time()) + timedelta(hours=6, minutes=15 * index)
    rid = "SAMPLE-" + room + (f"-{serial}" if serial else "")
    clean = index % 3 != 0
    verdict = "ready" if clean else "not-ready"
    if not serial:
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


STATES = ((False, False, False), (True, False, False), (True, True, False),
          (True, True, True), (True, True, False))


def example(db, prop, room, expected):
    db.execute("""SELECT m.*,a.room_id,c.cleaned,c.inspected,c.out_of_service,c.source_version
                  FROM mock_reservation m JOIN mock_assignment a USING(property_id,reservation_id)
                  JOIN mock_room_condition c USING(property_id,room_id)
                  JOIN mock_room r USING(property_id,room_id)
                  JOIN mock_guest_notice n USING(property_id,reservation_id)
                  WHERE m.property_id=%s AND a.room_id=%s AND a.origin='import'
                  AND m.status='confirmed' AND m.required_grade='B' AND r.grade='B'
                  AND a.starts_on=m.check_in_date AND a.ends_on=m.check_out_date
                  AND m.check_in_date=DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR)
                  AND n.operation_key=CONCAT('live-notice-',m.reservation_id)
                  FOR UPDATE""", (prop, room))
    rows = db.fetchall()
    if len(rows) != 1 or rows[0]["reservation_id"] not in expected:
        raise OperationConflict("자동 순환 대상이 아닌 예약입니다")
    row = rows[0]
    lock_assignment(db, prop, row["reservation_id"], room, row["assignment_version"])
    return row


def condition(db, row, state, key, now):
    prop, room = row["property_id"], row["room_id"]
    clean, inspected, broken = state
    db.execute("""UPDATE mock_room_condition SET cleaned=%s,inspected=%s,out_of_service=%s,
                  source_version=source_version+1,observed_at=UTC_TIMESTAMP(6)
                  WHERE property_id=%s AND room_id=%s""", (*state, prop, room))
    enqueue(db, dict(producer="housekeeping", eventType="RoomConditionChanged",
                     eventId=key, sourceId=room, sourceVersion=row["source_version"] + 1,
                     schemaVersion=1, propertyId=prop, occurredAt=now.isoformat(),
                     data=dict(roomId=room, cleaned=clean, inspected=inspected, outOfService=broken)))


def reservation_event(db, row, kind, now, event_id=None, **details):
    rid = row["reservation_id"]
    version = row["reservation_version"] + 1
    data = dict(reservationId=rid, reservationVersion=version,
                checkInDate=row["check_in_date"].isoformat(),
                checkOutDate=row["check_out_date"].isoformat(), **details)
    enqueue(db, dict(producer="pms", eventType=kind, schemaVersion=1,
                     eventId=event_id or f"live-{rid}-{version}", sourceId=rid, sourceVersion=version,
                     propertyId=row["property_id"], occurredAt=now.isoformat(), data=data))


def update_booking(db, row, now, cancel=False, event_id=None):
    check_in = row["check_in_at"]
    status = "cancelled" if cancel else "confirmed"
    if not cancel:
        check_in += timedelta(minutes=5 if row["reservation_version"] % 2 else -5)
    db.execute("""UPDATE mock_reservation SET status=%s,check_in_at=%s,
                  reservation_version=reservation_version+1,observed_at=UTC_TIMESTAMP(6)
                  WHERE property_id=%s AND reservation_id=%s""",
               (status, check_in, row["property_id"], row["reservation_id"]))
    reservation_event(db, row, "ReservationCancelled" if cancel else "ReservationChanged", now, event_id=event_id,
                      status=status, checkInAt=check_in.replace(tzinfo=timezone.utc).isoformat())


def revoke(db, row):
    prop, rid = row["property_id"], row["reservation_id"]
    version = row["assignment_version"]
    db.execute("""SELECT grant_id,room_id,assignment_version FROM mock_access_grant
                  WHERE property_id=%s AND reservation_id=%s AND revoked_at IS NULL FOR UPDATE""",
               (prop, rid))
    grants = db.fetchall()
    if len(grants) != 1 or grants[0]["room_id"] != row["room_id"] or grants[0]["assignment_version"] != version:
        raise OperationConflict("예제의 현재 권한이 일치하지 않습니다")
    access.revoke(db, ("access", prop, f"live-revoke-{rid}-{version}"), rid,
                  dict(reservationId=rid, roomId=row["room_id"], assignmentVersion=version,
                       grantId=grants[0]["grant_id"]))


def ensure_ready(db, row, now):
    if row["out_of_service"]:
        raise OperationConflict("고장 객실을 배정할 수 없습니다")
    if not row["cleaned"] or not row["inspected"]:
        condition(db, row, STATES[2], f"ready-{row['room_id']}-{row['source_version'] + 1}", now)


def swap(db, prop, rooms, now):
    ids = {"SAMPLE-" + room for room in rooms}
    pair = [example(db, prop, room, ids) for room in rooms]
    if pair[0]["check_out_date"] != pair[1]["check_out_date"]:
        raise OperationConflict("배정 교환 기간이 일치하지 않습니다")
    for row in pair:
        ensure_ready(db, row, now)
        revoke(db, row)
        db.execute("DELETE FROM mock_assignment WHERE property_id=%s AND reservation_id=%s AND origin='import'",
                   (prop, row["reservation_id"]))
        if db.rowcount != 1:
            raise OperationConflict("단일 배정만 교환할 수 있습니다")
    for row, room in zip(pair, reversed(rooms)):
        rid = row["reservation_id"]
        version = row["assignment_version"] + 1
        pms.replace_assignment(db, row, room, "import")
        body = dict(reservationId=rid, assignmentVersion=version, roomId=room)
        reservation_event(db, row, "AssignmentChanged", now, previousRoomId=row["room_id"],
                          roomId=room, assignmentVersion=version)
        access.prepare(db, ("access", prop, f"live-grant-{rid}-{version}"), rid,
                       dict(body, checkInDate=row["check_in_date"].isoformat(),
                            checkOutDate=row["check_out_date"].isoformat()))
        messaging.send_notice(db, ("messaging", prop, f"live-move-{rid}-{version}"), rid,
                              dict(body, noticeKind="room-change"))


def cycle_room(db, prop, room):
    rid = "SAMPLE-" + room
    db.execute("""SELECT c.property_id,c.room_id,c.source_version FROM mock_room_condition c
                  JOIN mock_reservation m ON m.property_id=c.property_id
                  JOIN mock_assignment a ON a.property_id=m.property_id AND a.reservation_id=m.reservation_id
                  JOIN mock_guest_notice n ON n.property_id=m.property_id AND n.reservation_id=m.reservation_id
                  WHERE c.property_id=%s AND c.room_id=%s AND m.reservation_id=%s
                  AND n.operation_key=CONCAT('live-notice-',m.reservation_id)
                  AND m.status='confirmed' AND a.origin='approved' AND a.room_id=%s
                  AND a.starts_on=m.check_in_date AND a.ends_on=m.check_out_date FOR UPDATE""",
               (prop, room, rid, str(EXTRA[prop].stop)))
    original = db.fetchone()
    if not original:
        return example(db, prop, room, {rid})
    db.execute("""SELECT 1 FROM mock_assignment a JOIN mock_reservation m USING(property_id,reservation_id)
                  WHERE a.property_id=%s AND a.room_id=%s AND m.status='confirmed' LIMIT 1 FOR UPDATE""",
               (prop, room))
    if db.fetchone():
        return None
    return original


def change(runtime, prop):
    with runtime.transaction() as db:
        rooms = [str(i) for i in EXTRA[prop][:5]]
        db.execute("SELECT room_id FROM mock_room WHERE property_id=%s AND room_id=%s FOR UPDATE",
                   (prop, rooms[0]))
        if not db.fetchone():
            return
        prefix = f"cycle-{prop}-"
        db.execute("""SELECT event_id FROM event_outbox WHERE producer IN ('housekeeping','pms')
                      AND event_id LIKE %s ORDER BY event_id DESC LIMIT 1""", (prefix + "%",))
        last = db.fetchone()
        suffix = last["event_id"][len(prefix):] if last else "000000000000"
        if len(suffix) != 12 or not suffix.isascii() or not suffix.isdigit():
            raise OperationConflict("예제 순번이 올바르지 않습니다")
        count = int(suffix)
        cycle, step = divmod(count, len(STATES))
        now = runtime.clock.astimezone(timezone.utc)
        db.execute("SELECT DATE(UTC_TIMESTAMP()+INTERVAL 9 HOUR) AS today")
        today = db.fetchone()["today"]
        db.execute("SELECT check_in_date FROM mock_reservation WHERE property_id=%s AND reservation_id=%s",
                   (prop, "SAMPLE-" + rooms[0]))
        seed = db.fetchone()
        if not seed or seed["check_in_date"] != today:
            return
        room = cycle_room(db, prop, rooms[0])
        key = f"{prefix}{count + 1:012}"
        if room is not None:
            condition(db, room, STATES[step], key, now)
        if step == 1 or room is None:
            booking = example(db, prop, rooms[3], {"SAMPLE-" + rooms[3]})
            update_booking(db, booking, now, event_id=key if room is None else None)
        if step == 2:
            swap(db, prop, (rooms[1], rooms[4]), now)
        elif step == 4:
            rid = "SAMPLE-" + rooms[2] + (f"-{cycle}" if cycle else "")
            old = example(db, prop, rooms[2], {rid})
            ensure_ready(db, old, now)
            revoke(db, old)
            update_booking(db, old, now, cancel=True)
            add(db, prop, rooms[2], 2, now.replace(tzinfo=None), cycle + 1)


def run(runtime, stop):
    while True:
        for prop in EXTRA:
            if stop.wait(10):
                return
            try:
                change(runtime, prop)
            except (pymysql.MySQLError, OperationConflict):
                logging.exception("예제 이벤트 생성 실패")
