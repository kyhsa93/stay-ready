# 서울 예약 A의 객실 변경

저장소 루트에서 격리된 테스트 프로젝트와 비어 있는 로컬 포트로 실행한다. 예시는 가상 지점 1개, 객실 3개, 예약 2개다.

```sh
export SIM_MODE=demo SIM_PROPERTY_COUNT=1 SIM_ROOM_COUNT=3 SIM_RESERVATION_COUNT=2
export FRONTEND_PORT=13001 BACKEND_PORT=18001
project=sr-demo-$(date +%s)
docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" up --build --wait
docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" logs event-generator
```

1. 생성기는 초기 상태의 p1 예약 A가 1203호에 있을 때만 정비 원본 버전 1에 고장을 한 번 요청한다. 로그의 eventId로 확인한다. 같은 데이터로 재시작하면 추가 고장을 만들지 않는다.
2. [예약 A](http://127.0.0.1:13001/properties/p1/arrivals/A)에서 고장 반영 후 **객실 변경 확인**을 연다. 반영 전이라면 상세를 새로 고친다. 현재 객실은 1203호이며 이전 권한 회수만 먼저 진행된다. 승인 전에는 배정 변경과 신규 안내가 없다.
3. 1205를 선택하고 **승인 검토**에서 기존 객실과 후보를 대조한 뒤 **승인**한다. 배정과 회수가 모두 확인돼야 새 권한 발급과 안내를 진행한다. 진행 화면에서 네 단계 완료와 1205호 준비 완료를 확인한다.
4. 다음 명령으로 승인 전후를 대조한다. 예약의 객실은 1203에서 1205로 바뀐다. 기존 권한은 회수 시각이 생기고 새 권한은 회수 시각이 비어 있다. 초기 안내를 제외한 성공 안내는 0건에서 1건이 된다.

```sh
docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" exec -T database sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u stayready stayready' <<'SQL'
SELECT room_id, readiness FROM arrival WHERE property_id='p1' AND reservation_id='A';
SELECT room_id, revoked_at FROM mock_access_grant WHERE property_id='p1' AND reservation_id='A';
SELECT COUNT(*) FROM mock_guest_notice WHERE property_id='p1' AND reservation_id='A'
  AND notice_kind='room-change' AND status='succeeded';
SQL
docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" down
```

반복할 때는 새 프로젝트 이름을 쓴다. 일반 종료는 데이터를 유지한다. 회수 확인을 보류하는 검사는 tests/e2e/test_webhooks.py의 test_confirmation_order_gates_new_grant를 사용한다.
