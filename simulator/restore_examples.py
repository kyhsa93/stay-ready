import os
from pathlib import Path

import pymysql
from pymysql.constants import CLIENT

from .live_examples import expand
from .runtime import Runtime


def eligible(cursor):
    cursor.execute("SELECT property_id, name, time_zone FROM property ORDER BY property_id")
    if cursor.fetchall() != (("p1", "서울", "Asia/Seoul"), ("p2", "부산", "Asia/Seoul")):
        return False
    cursor.execute("SELECT 1 FROM arrival LIMIT 1")
    if cursor.fetchone():
        return False
    cursor.execute("SHOW FULL TABLES WHERE Table_type = 'BASE TABLE'")
    for table, _ in cursor.fetchall():
        if table in ("property", "arrival"):
            continue
        if table == "scheduled_property_check":
            cursor.execute(
                "SELECT 1 FROM scheduled_property_check WHERE status <> 'succeeded' "
                "OR NOT REGEXP_LIKE(check_id, '^periodic-[0-9]+$', 'c') LIMIT 1"
            )
        else:
            identifier = table.replace("`", "``")
            cursor.execute(f"SELECT 1 FROM `{identifier}` LIMIT 1")
        if cursor.fetchone():
            return False
    return True


def main():
    if os.environ.get("SIM_NETWORK") != "compose" or "SIM_MODE" in os.environ:
        raise ValueError("일반 Compose 환경에서만 예제를 등록할 수 있습니다")
    config = Runtime(os.environ).db
    with pymysql.connect(**config, client_flag=CLIENT.MULTI_STATEMENTS) as connection:
        with connection.cursor(pymysql.cursors.Cursor) as cursor:
            cursor.execute("SELECT GET_LOCK('stayready.examples', 15)")
            if cursor.fetchone() != (1,):
                raise TimeoutError("예제 등록 잠금을 획득하지 못했습니다")
            try:
                if eligible(cursor):
                    cursor.execute(Path("/examples.sql").read_text(encoding="utf-8").strip().removesuffix("COMMIT;"))
                    while cursor.nextset():
                        pass
                expand(cursor)
                connection.commit()
            finally:
                connection.rollback()
                cursor.execute("SELECT RELEASE_LOCK('stayready.examples')")


if __name__ == "__main__":
    main()
