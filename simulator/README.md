# 모의 서비스 실행 기반

저장소 루트에서 [E2E 환경](../tests/e2e/README.md)의 의존성을 설치한 뒤 실행한다.

```sh
python -B -m pytest simulator -q -p no:cacheprovider
```

실행기는 테스트별로 Wiki 스키마가 설치된 MySQL의 MYSQL_HOST, MYSQL_PORT, MYSQL_DATABASE, MYSQL_USER, MYSQL_PWD와 E2E_CLOCK, E2E_URLS, E2E_TOKENS를 전달해 `python -m simulator`를 실행한다. 이 명령은 app을 제외한 네 모의 서비스를 지정된 127.0.0.1 포트에서 시작한다. SIGTERM으로 종료한다. SIM_PROPERTIES는 worker가 접근 가능한 지점의 JSON 배열이며 기본값은 `["p1","p2"]`다. SIM_SEED 기본값은 stayready다. 서비스별 난수열과 가상 시계는 새 프로세스를 시작할 때 초기화된다. DB 초기화는 테스트 실행기가 담당한다.

TC-36·37의 기반 검사에서만 probe를 주입해 MySQL 데이터베이스 이름과 서버 시각을 확인한다. 일반 기동에서는 인증과 지점 확인을 통과해도 등록되지 않은 경로는 404를 반환한다. 원본 조회와 명령은 후속 작업에서 dispatch에 연결한다.

## 원본 목록

S01·03·05·06은 `runtime.snapshots[service].page(property_id, resource, filters, load, limit=50, cursor=None)`로 HTTP 상태, 본문, 헤더를 얻는다. filters에는 페이지 인자를 제외한 검증된 검색 조건을 넣는다. load는 단일 트랜잭션에서 정렬된 items, sourceVersion, observedAt을 반환한다. 이후 페이지는 원본을 다시 읽지 않는다. 서비스마다 최근 다중 페이지 스냅샷 256개를 메모리에 보관한다. 한도 초과 또는 `runtime.snapshots[service].expire(snapshot_id)` 호출 시 만료되어 409를 반환한다. 프로세스를 다시 시작하면 이전 커서는 유효하지 않다.
