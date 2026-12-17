import os
import re
from pathlib import Path

import pytest

from tests.compose_startup import run


@pytest.fixture
def db(run):
    def sql(statement):
        return run("", "exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -B -r -u stayready stayready -e "$1"',
                   "test", statement, timeout=240).stdout.strip()

    try:
        run("", "up", "--wait", "database", timeout=180)
        sql("SET cte_max_recursion_depth=100001; CREATE TABLE scale_ids (n INT PRIMARY KEY); "
            "INSERT INTO scale_ids WITH RECURSIVE ids AS "
            "(SELECT 1 n UNION ALL SELECT n+1 FROM ids WHERE n<100000) SELECT n FROM ids")
        yield sql
    finally:
        run("", "down", "--volumes", timeout=90)


def measure(db, label, query):
    result = db(f"EXPLAIN ANALYZE {query};" + (
        f"SET @t=NOW(6); {query}; SELECT CONCAT('us=',TIMESTAMPDIFF(MICROSECOND,@t,NOW(6)));"
    ) * 21)
    times = [int(x) for x in re.findall(r"^us=(\d+)$", result, re.M)][1:]
    assert len(times) == 20
    print(label, "p95_us", sorted(times)[18], flush=True)
    print("\n".join(line for line in result.splitlines() if "->" in line), flush=True)


@pytest.mark.skipif(os.getenv("RUN_SQL_SCALE") != "1", reason="격리 MySQL 필요")
def test_inbox(db):
    source = next(Path(__file__).resolve().parents[1].glob("backend/src/main/**/JdbcEventStore.kt")).read_text()
    eligible = source.split("private val eligible =", 1)[1].split("\n\n", 1)[0]
    pending = source.split("override fun pending(", 1)[1].split("val args", 1)[0]
    origins = re.findall(r'"([^"]+)"', source.split("private val source: String", 1)[1].split("private val position", 1)[0])
    eligible_sql = "".join(re.findall(r'"([^"]+)"', eligible))
    condition, order = re.findall(r'"([^"]+)"', pending)
    lock = source.split("private fun consumeNext(", 1)[1].split("*subscriberFilter", 1)[0]
    locked, lock_order = re.findall(r'"([^"]+)"', lock)
    position = "p.received_at,p.producer,p.event_id"

    def statement(where, suffix):
        sql = "".join(origins[:2]) + where + eligible_sql + suffix.replace("$position", position)
        return sql.replace("?", "'readiness'", 3).replace("?", "UTC_TIMESTAMP(6)")

    query = statement(condition, order)
    consume = statement(locked.replace("?", "'readiness'", 1).replace("?", "NULL"), lock_order)
    assert "LIMIT 100" in query and "subscriber_retry" in query
    assert db("SELECT COUNT(*) FROM subscriber_pending_ready") == "0"
    previous = 0
    for size in (1000, 10000, 100000):
        db(f"INSERT INTO event_inbox SELECT 'pms',LPAD(n,6,'0'),'p1','test',JSON_OBJECT(),"
           f"'2026-01-01' FROM scale_ids WHERE n>{previous} AND n<={size};"
           f"INSERT INTO subscriber_receipt SELECT 'readiness','pms',LPAD(n,6,'0'),NOW(6) "
           f"FROM scale_ids WHERE n>{previous} AND n<={size}; ANALYZE TABLE event_inbox,subscriber_receipt")
        assert not db(query) and not db(consume)
        measure(db, (size, 0), query)
        db("INSERT INTO event_inbox SELECT 'pms',CONCAT('z',n),'p1','test',JSON_OBJECT(),"
           "'2026-01-01' FROM scale_ids WHERE n<=3")
        assert len(db(query).splitlines()) == 3
        measure(db, (size, 3), query)
        assert db(consume).split("\t")[1] == "z1"
        measure(db, (size, "locked"), consume)
        db("INSERT INTO subscriber_receipt VALUES ('readiness','pms','z1',NOW(6))")
        assert db(query).split("\t")[1] == "z2"
        cursor = source.split("val cursor =", 1)[1].split("return events", 1)[0]
        after = "".join(re.findall(r'"([^"]+)"', cursor)).replace("?", "'pms'", 1).replace("?", "'z1'")
        page = statement(condition, after + order)
        assert db(page).split("\t")[1] == "z2"
        db("INSERT INTO subscriber_retry (subscriber,producer,event_id,attempts,next_attempt_at,quarantined_at) "
           "VALUES ('readiness','pms','z2',1,'2099-01-01',NULL),('readiness','pms','z3',3,NULL,NOW(6))")
        assert not db(page) and not db(consume)
        db("UPDATE subscriber_retry SET next_attempt_at='2026-01-01' WHERE event_id='z2'")
        assert db(page).split("\t")[1] == "z2"
        db("DELETE FROM subscriber_retry WHERE event_id IN ('z2','z3')")
        db("DELETE FROM subscriber_receipt WHERE event_id='z1'")
        assert db(query).split("\t")[1] == "z1"
        db("DELETE FROM event_inbox WHERE event_id LIKE 'z%'")
        previous = size
