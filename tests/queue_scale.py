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
@pytest.mark.parametrize("table,ordering,projection", [
    ("readiness_check", "requested_at,check_id", "requested_at,check_id"),
    ("scheduled_property_check", "updated_at,property_id,check_id", "property_id,check_id"),
])
def test_queue(db, table, ordering, projection):
    check = table == "readiness_check"
    default = "completed" if check else "succeeded"
    trigger = " AND trigger_kind <> 'scheduled'" if check else ""
    query = f"SELECT {projection} FROM bench WHERE status='pending'{trigger} ORDER BY {ordering} LIMIT 100"
    for indexed in (False, True):
        db(f"DROP TABLE IF EXISTS bench; CREATE TABLE bench LIKE {table}")
        names = db("SELECT DISTINCT INDEX_NAME FROM information_schema.statistics "
                   "WHERE table_schema=DATABASE() AND table_name='bench' AND column_name='status' AND seq_in_index=1")
        for name in names.splitlines():
            assert re.fullmatch(r"\w+", name)
            db(f"ALTER TABLE bench DROP INDEX `{name}`")
        if indexed:
            db(f"ALTER TABLE bench ADD INDEX queue_order (status,{ordering})")
        previous = 0
        for size in (1000, 10000, 100000):
            if check:
                insert = (
                    "INSERT INTO bench (check_id,property_id,reservation_id,generation,trigger_kind,"
                    "requested_at,finished_at,status,verdict) "
                    "SELECT CONCAT('id',n),'p1','SAMPLE-1203',n,'event',"
                    "TIMESTAMPADD(SECOND,n,'2026-01-01'),NOW(6),'completed','ready' "
                )
            else:
                insert = ("INSERT INTO bench SELECT 'p1',CONCAT('id',n),'2026-01-01','succeeded',"
                          "TIMESTAMPADD(SECOND,n,'2026-01-01') ")
            cost = db(f"SET @t=NOW(6); {insert} FROM scale_ids WHERE n>{previous} AND n<={size}; "
                      "SELECT TIMESTAMPDIFF(MICROSECOND,@t,NOW(6))")
            print(table, indexed, size - previous, "insert_us", cost, flush=True)
            for count in (0, size // 100, size // 2):
                if count:
                    change = ",finished_at=NULL,verdict=NULL" if check else ""
                    db(f"UPDATE bench SET status='pending'{change} ORDER BY check_id LIMIT {count}")
                db("ANALYZE TABLE bench")
                assert len(db(query).splitlines()) == min(count, 100)
                measure(db, (table, indexed, size, count), query)
            revert = ",finished_at=NOW(6),verdict='ready'" if check else ""
            db(f"UPDATE bench SET status='{default}'{revert} WHERE status='pending'")
            previous = size
