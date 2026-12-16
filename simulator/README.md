# 모의 서비스 실행 기반

저장소 루트에서 [E2E 환경](../tests/e2e/README.md)의 의존성을 설치한 뒤 실행한다.

```sh
python -B -m pytest simulator -q -p no:cacheprovider
```

실행기는 테스트별로 Wiki 스키마가 설치된 MySQL의 MYSQL_HOST, MYSQL_PORT, MYSQL_DATABASE, MYSQL_USER, MYSQL_PWD와 E2E_CLOCK, E2E_URLS, E2E_TOKENS를 전달해 `python -m simulator`를 실행한다. 이 명령은 app을 제외한 네 모의 서비스를 지정된 127.0.0.1 포트에서 시작한다. SIGTERM으로 종료한다. SIM_PROPERTIES는 worker가 접근 가능한 지점의 JSON 배열이며 기본값은 `["p1","p2"]`다. SIM_SEED 기본값은 stayready다. 서비스별 난수열과 가상 시계는 새 프로세스를 시작할 때 초기화된다. DB 초기화는 테스트 실행기가 담당한다.

TC-36·37의 기반 검사에서만 probe를 주입해 MySQL 데이터베이스 이름과 서버 시각을 확인한다. 일반 기동에서는 인증과 지점 확인을 통과해도 등록되지 않은 경로는 404를 반환한다. S01~06과 B02~06은 모의 DB에만 연결한다.

## 원본 목록

S01·03·05·06은 `runtime.snapshots[service].page(property_id, resource, filters, load, limit=50, cursor=None)`로 HTTP 상태, 본문, 헤더를 얻는다. filters에는 페이지 인자를 제외한 검증된 검색 조건을 넣는다. load는 단일 트랜잭션에서 정렬된 items, sourceVersion, observedAt을 반환한다. 이후 페이지는 원본을 다시 읽지 않는다. 서비스마다 최근 다중 페이지 스냅샷 256개를 메모리에 보관한다. 한도 초과 또는 `runtime.snapshots[service].expire(snapshot_id)` 호출 시 만료되어 409를 반환한다. 프로세스를 다시 시작하면 이전 커서는 유효하지 않다.

## 테스트 제어

`E2E_CONTROL_ENABLED=1`로 시작한 경우에만 각 서비스의 로컬 `POST /__control`에 worker Bearer 토큰과 JSON 객체를 전달한다. 요청의 service는 수신 서비스와 일치해야 한다. 예를 들어 가상 객실 고장을 기록하고 동일 트랜잭션에서 웹훅을 예약하려면 다음 요청을 사용한다.

```json
{"service":"housekeeping","action":"set-room-condition","details":{"propertyId":"p1","roomId":"1203","cleaned":true,"inspected":true,"outOfService":true}}
```

발신자별 가상 전달 시간을 advance-clock의 seconds만큼 전진시키고, 영구 거부된 이벤트는 원인 해소 후 resume-delivery의 eventId로 재개한다. received-requests는 해당 서비스의 최근 10,000개 업무 요청 중 pathPrefix에 맞는 기록만 반환한다. 인증 헤더와 본문은 저장하지 않는다. 실패 주입과 보류·해제 인자는 tests/e2e의 env.control 호출을 따른다. 테스트마다 독립 DB와 새 프로세스를 사용해 기록과 시드를 초기화한다.
