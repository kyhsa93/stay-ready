"""SC/AC-02~06 MySQL 지점 잠금 및 예약 행 경합 대조."""
import re
from concurrent.futures import ThreadPoolExecutor

from tests.compose_startup import ROOT, run, services, until


def zone_query(file):
    source = (ROOT / "backend/src/main/kotlin/stayready" / file).read_text()
    return re.search(r'"(SELECT time_zone FROM property WHERE property_id=\?[^"]*)"', source)[1]


def test_property_contention(run):
    services(run, "")
    repository = (ROOT / "backend/src/main/kotlin/stayready/readiness/infrastructure/persistence/BatchRepositoryImpl.kt").read_text()
    mode = re.search(r'load\(propertyId, checkId, "( FOR UPDATE[^"]*)"\)', repository)[1]
    batch = ("SELECT p.time_zone FROM scheduled_property_check b JOIN property p USING(property_id) "
             "WHERE b.property_id=? AND b.check_id='batch458'" + mode)
    event = zone_query("delivery/infrastructure/JdbcEventStore.kt")

    def sql(statement):
        return run("", "exec", "-T", "database", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"',
                   "test", statement).stdout.strip()

    def transaction(query, prop, reservation):
        return (
            "START TRANSACTION;" + query.replace("?", f"'{prop}'") + ";"
            f"SELECT 1 FROM arrival WHERE property_id='{prop}' "
            f"AND reservation_id='SAMPLE-{reservation}' FOR UPDATE;"
        )

    def measure(holder):
        with ThreadPoolExecutor(max_workers=4) as pool:
            lock = pool.submit(sql, transaction(holder, "p1", 1203) +
                               "SELECT GET_LOCK('qa458',0); DO SLEEP(5); COMMIT")
            until(lambda: sql("SELECT IS_USED_LOCK('qa458') IS NOT NULL") == "1", 5)
            probes = [pool.submit(sql, "SET @t=NOW(6);" + transaction(event, p, r) +
                                  "SELECT TIMESTAMPDIFF(MICROSECOND,@t,NOW(6)); COMMIT")
                      for p, r in [("p1", 1203), ("p1", 1205), ("p2", 801)]]
            lock.result()
            result = []
            for probe in probes:
                zone, found, elapsed = probe.result().splitlines()
                assert (zone, found) == ("Asia/Seoul", "1")
                result.append(int(elapsed) / 1000)
            print(holder, "동일 예약·별도 예약·다른 지점 대기(ms)", result)
            return result

    try:
        run("", "up", "--wait", "database", timeout=180)
        sql("INSERT INTO scheduled_property_check VALUES ('p1','batch458',CURRENT_DATE,'pending',UTC_TIMESTAMP())")
        samples = [measure(event), measure(batch)]
        for same, other, control in samples:
            assert same > 500 and control < same / 2
            assert other < same / 2
    finally:
        run("", "down", "--volumes", timeout=120)
