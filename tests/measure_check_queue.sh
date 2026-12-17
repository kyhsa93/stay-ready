set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=sr456bench$(python3 -c 'import uuid; print(uuid.uuid4().hex[:12])')
trap 'docker compose down -v >/dev/null 2>&1' EXIT
docker compose up --wait database
docker compose exec -T database sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready' <<'SQL'
CREATE TABLE bench LIKE readiness_check;
SET cte_max_recursion_depth=100001;
INSERT INTO bench(check_id,property_id,reservation_id,generation,trigger_kind,requested_at,status)
WITH RECURSIVE ids AS (SELECT 1 n UNION ALL SELECT n+1 FROM ids WHERE n<100000)
SELECT CONCAT('id',n),'p1','SAMPLE-1203',n,'event',TIMESTAMPADD(SECOND,n,'2026-01-01'),'pending' FROM ids;
SQL
for count in 100000 1000 0;do
docker compose exec -T database sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"' exec "DELETE FROM bench WHERE generation>$count"
for query in "SELECT check_id FROM bench WHERE status='pending' AND trigger_kind <> 'scheduled' ORDER BY requested_at,check_id" "SELECT requested_at,check_id FROM bench WHERE status='pending' AND trigger_kind <> 'scheduled' ORDER BY requested_at,check_id LIMIT 100";do
docker compose exec -T database sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u stayready stayready -e "$1"' exec "SET @t=NOW(6);$query;SELECT TIMESTAMPDIFF(MICROSECOND,@t,NOW(6))" |awk -v n=$count '{b+=length($0)+1}END{print n,NR-1,b-length($0)-1,$0}'
done;done
