# 예약 준비와 객실 변경의 일관성 설계

[인수 정책](requirements.md)과 [시나리오](scenarios.md), [Wiki](https://github.com/kyhsa93/stay-ready/wiki) 9a5eafb의 Domain-Model, Domain-Events, Database-DDL을 따른다. HTTP 명세는 #42·#43, 전달 스키마는 #44에서 관리한다. 모든 원본은 모의 서비스다.

## 운영 화면의 API 경계 (#279)

[화면 경로와 복귀 정책](scenarios.md), [운영 계약](../contracts/stayready/openapi.yaml), [프론트엔드 검사](frontend-checks.md)를 함께 적용한다. app → widgets → features → entities → shared 방향으로만 의존한다. app이 주소와 서버 진입점을 맡고 widgets가 목록·상세·변경 화면을 조합한다. features는 필터·재검사·승인을, entities는 지점·예약·변경의 조회와 표시를 맡는다. 같은 계층의 독립 기능은 상위에서 공개 API로 조합한다. 준비 판정과 후보 적격성은 백엔드 결과를 사용한다.

브라우저는 같은 출처의 app Route Handler를 통해서만 요청한다. 서버는 허용된 작업과 메서드, 경로 변수, 쿼리, 본문 및 변경 요청의 출처를 검사한다. 모의 운영자 Bearer 값과 백엔드 주소는 서버 전용 환경 변수에서 읽는다. 클라이언트 번들·저장소·직렬화된 속성·로그에 자격을 넣지 않는다. 클라이언트는 서버 전용 모듈을 가져오지 않는다. shared/api에서 src/shared/api/generated/의 타입과 openapi-fetch로 요청을 구성한다. UI에서 직접 fetch하지 않는다.

서버 어댑터는 아래 성공 상태와 스키마, 오류의 Error 본문을 Zod로 검사한다. 필수 값·열거형·날짜·페이지 구조·식별자와 부모 관계를 확인한다. Location과 changeHref는 예상 경로와 대조하고 임의 주소를 추적하지 않는다. 알 수 없는 상태나 깨진 응답은 캐시에 넣지 않고 조회 실패와 재조회 동작을 표시한다. 쓰기 응답이 불명확하면 아래 복구 절차를 따른다.

| 작업 | 호출 위치와 성공 응답 | 화면 동작과 복구 |
|---|---|---|
| U01 | 지점 선택 및 직접 진입 권한 확인 GET 200 PropertyPage | 다음 페이지까지 허용 지점을 확인한다. 빈 목록에는 다시 조회를 제공한다. |
| U02 | 입실 목록 상단 GET 200 Summary | 현지 당일 전체 집계를 필터와 분리한다. 실패를 0건으로 표시하지 않는다. |
| U03 | 입실 목록 GET 200 ArrivalPage | priority와 readiness의 유효한 교집합만 전달한다. 빈 목록에서 필터 해제와 지점 선택을 제공한다. |
| U04 | 예약 상세와 변경 화면 진입 GET 200 Detail | 최신 activeRoomChangeId를 확인한다. 404는 대상 없음으로 표시하고 필터를 유지한 목록으로 안내한다. |
| U05 | 상세 이력 GET 200 HistoryPage | 최신순으로 표시한다. 이력 오류는 별도 재조회하고 취소 이력을 현재 유효한 예약으로 해석하지 않는다. |
| U06 | 변경 화면 진입과 진행 조회 GET 200 Change | reservationId 불일치나 404면 후보를 숨기고 상세로 돌아간다. 활성 변경의 review 단계에서만 pending 제안을 선택한다. |
| U07 | 상세의 명시적 재검사 POST 201 또는 재생 200 Check | 본문 없이 요청한다. 한 동작에 Idempotency-Key 하나를 보관하고 응답 유실 시 같은 지점·예약·키로만 복구한다. Location의 검사 ID와 본문 id를 대조한다. |
| U08 | 재검사 진행 영역 GET 200 Check | pending만 반복한다. failed는 reasonCode를, superseded는 supersededByCheckId를 표시하고 과거 판정을 적용하지 않는다. completed의 readiness가 excluded이면 취소 복귀 정책을 따른다. |
| U09 | 변경 화면 승인 확인 PUT 201 또는 재생 200 Approval | 선택한 제안의 expectedReservationVersion을 보낸다. 409는 기존 선택을 폐기하고 U04·U06을 갱신한다. 503은 미접수로 표시하고 최신 상태 확인 후 다시 승인을 받는다. |
| U10 | 승인 이력 및 U09 응답 유실 복구 GET 200 Approval | 변경·제안·객실·버전을 대조한다. 기록이 있으면 U06으로 진행을 확인한다. 404는 승인 미확인으로 표시한다. U04·U06 재확인 후 명시적 재시도만 같은 URI와 본문으로 허용한다. |
| U12 | 입실 목록의 알림 센터 GET 200 NotificationFeed | 지점별 최근 외부 이벤트 30건을 표시한다. 빈 목록·조회 실패를 구분하고 재시도를 제공한다. |

400은 입력을 바로잡고 401은 세션 데이터를 비우고 인증 복구를 안내한다. 403은 지점 데이터와 조작을 숨기고 /에서 다시 선택한다. 그 외 404는 해당 자원 조회를 멈추고 부모 화면을 갱신한다. 404만으로 취소를 단정하지 않는다. 취소 확인 시 변경과 재검사를 중단하고 기존 필터의 목록으로 복귀한다.

### 조회 수명과 중복 방지

- 서버 응답은 no-store로 처리한다. 클라이언트 메모리 키는 세션·작업 번호·지점 ID(U01 제외)에 해당하는 예약·변경·제안·검사 ID와 페이지 인자를 붙인다. 필터는 U03 키에만 넣는다. 지점 변경 시 선택과 필터를 초기화한다. 뒤로 가기는 주소의 필터를 복원하고 직접 진입과 새로고침은 권한과 첫 페이지부터 다시 확인한다.
- U05(SC-11)의 검사 종료 이벤트는 정기 검사 여부를 내부적으로 전달한다. readiness는 매 검사 결과와 마지막 검사 시각을 기존 규칙대로 저장한다. reporting은 같은 예약 잠금과 트랜잭션 안에서 해당 지점·예약에 마지막으로 기록한 `recheck`와 결과·사유가 모두 같은 정상 종료 정기 검사만 이력 삽입을 생략한다. 동일 시각은 `history_id`로 구분한다. 중간에 다른 종류의 이력이 있어도 검사끼리 비교한다. 첫 검사, 실패와 복구, 대체된 검사, 수동·이벤트·최종 검사는 유지한다. 기존 행과 외부 API는 변경하지 않는다.
- 예약 상세의 History는 shared/api의 HistoryPage를 사용한다. 제목과 닫기 버튼은 고정하고 모든 페이지와 더 보기를 하나의 높이 제한 영역에 둔다. 긴 목록에서는 키보드로 진입·스크롤·이탈할 수 있고 다음 페이지를 읽어도 본문이 늘어나지 않는다. TC-11은 같은 시각의 정기 검사 반복과 사유 변경 전후의 개별 검사·이력 건수, 여러 페이지 조회 전후의 본문 높이와 마지막 항목 접근을 확인한다.
- 동일 키의 진행 중인 GET은 공유한다. 경로 변경과 무효화 시 이전 요청을 취소하고 세대가 지난 응답은 버린다. U07·U09 접수 및 결과 확정, 경합·취소 시 해당 지점 U02와 모든 필터·페이지의 U03, 대상 예약 U04·U05와 관련 U06·U08·U10을 무효화하고 보이는 항목만 다시 읽는다.
- U08 pending과 U06 awaiting-confirmations, preparing-access, dispatching-notice, rechecking만 응답 종료 2초 뒤 다음 GET을 예약한다. review·blocked는 사유와 수동 갱신을 제공한다. 종료 상태, 오류, 60초 경과, 화면 이탈 또는 지점 전환 시 타이머를 해제한다. 시간 초과는 결과 미확인으로 표시하고 조회만 재개한다.
- 제출 즉시 해당 동작을 잠그고 연속 클릭을 무시한다. 결과 불명 시 새 제출을 막고 기존 요청 복구만 제공한다. 화면 복원·폴링·새로고침은 승인이나 재검사를 전송하지 않는다.

### 외부 사건의 화면 반영 (#335)

- [공유 조회 구독](../frontend/src/shared/api/query.ts)에서 화면이 보이고 온라인일 때 구독자가 있는 U02·U03·U04·U05·U12만 직전 GET 완료 5초 뒤 다시 읽는다. 이력은 U05를 구독할 때부터 적용한다. 같은 키의 구독자가 여럿이어도 진행 요청과 예약 타이머는 각각 최대 하나다. 연속 노출 중 별도 조작이나 무효화가 없으면 최초 요청부터 60초 미만에 키당 최초 포함 최대 12회다. U01·U10은 주기 조회하지 않는다.
- 각 GET 시작부터 화면 반영까지 1초 이하인 정상 환경에서 서버 조회 결과가 변경된 시점부터 7초 안에 표시한다. 변경 직전에 시작한 조회의 잔여 1초와 다음 조회 대기 5초, 새 조회·렌더링 1초를 포함한다. SC-02 고장과 복구, SC-07 주의·긴급 전환을 가짜 타이머와 Playwright에서 검증한다. 운영 화면은 서버가 판정한 상태를 읽는다.
- 숨김·오프라인에는 자동 조회를 중지한다. 화면 이탈·지점 변경으로 마지막 구독자가 사라진 키도 요청과 타이머를 취소하고 늦은 응답을 폐기한다. 복귀 시 보임과 온라인 조건이 모두 충족되면 활성 키당 즉시 한 번만 조회한다. U06·U08은 진행 중인 경우에만 기존 2초 주기로 재개하며 최초 60초 기한을 연장하지 않는다. 정기 갱신으로 지점 전체를 무효화하거나 종료된 작업의 폴링을 다시 시작하지 않는다.
- SC-11에서 자동 갱신은 지점과 주소의 priority·readiness를 유지하고 필터는 U03에만 적용한다. 갱신 대기 중 기존 화면을 로딩 화면으로 교체하지 않는다. 같은 변경 건·제안·객실·예약 버전이 유효하면 승인 창과 선택을 보존한다. 취소·버전 변경·제안 무효화 시 이전 선택으로 승인할 수 없다. 제출 중 잠금과 결과 미확인 상태를 보존하고 자동 U07·U09 호출은 각각 0건이다.

2T에서는 SC-01의 준비 완료와 승인 부재, SC-11의 지점별 집계와 늦은 응답 폐기, SC-03의 409 후 후보 재조회, SC-30의 동일 키·Location 재사용을 네트워크 호출 기록과 화면에서 대조한다. 승인 응답 유실 후 U10 확인, 잘못된 응답 차단, 폴링 종료와 직접 진입은 별도 화면 검증이 필요하다.

## 경계와 소유권

backend/src/main/kotlin/stayready 아래 업무 컨텍스트마다 domain, application, interfaces, infrastructure를 둔다. 아래 포트명은 application 소유다. 입력은 지점 ID와 예약 ID의 조합을 기본으로 한다. 객실도 지점과 원본 ID로 식별한다.

| 패키지 | 도메인 책임과 저장 대상 | 주요 포트와 입출력 |
|---|---|---|
| readiness | ReadinessCase가 arrival과 검사 세대, 다섯 관측, 문제의 생애를 소유한다. 배치별 실행은 scheduled_property_check로 분리한다. | CheckReservation은 예약 참조와 검사 원인으로 검사 ID를 반환한다. SourceReader는 관측 시각·버전·확인 여부를 포함한 원본을 반환한다. |
| change | RoomChangeCase가 변경 단계, 후보와 승인 사실을 관리한다. 같은 문제에 활성 변경 건은 하나다. | ApproveProposal은 변경·제안 ID와 기대 예약 버전을 받아 승인 기록을 반환한다. CandidateReader는 기간과 등급으로 후보별 근거를 얻는다. |
| dispatch | Operation은 논리 작업별 인계·시도 순서와 중복 방지를 소유한다. 실행 가능 여부는 요청한 준비 건 또는 변경 건이 결정한다. | CommandGateway는 작업 키와 요청을 받아 접수 결과를 반환하며 상태 조회와 번호별 재시도를 분리한다. |
| delivery | 발신자별 수신 기록, 발행 대기, 구독자별 수신 확인을 관리한다. | EventStore는 발신자와 ID로 원문을 저장하고 구독자별 처리 여부를 반환한다. |
| reporting | 지점·예약 조회 모델과 reservation_history, 평가 실행별 표본·비교·지표를 관리한다. | OperatorQuery는 허용 범위와 검색 조건으로 응답 모델을 반환한다. RunEvaluation은 정답과 관측을 받아 실행 ID를 반환한다. |

공통 기능은 `stayready.shared.<기능>.<계층>`에 둔다. 같은 Gradle 프로젝트 안에서 패키지로 경계를 관리한다. 입실 여부와 변경 승인을 판정하는 규칙, Aggregate와 저장소는 각 업무 컨텍스트가 소유한다.

| 공통 패키지 | 책임 |
|---|---|
| cqrs | 메시지 계약과 Spring 처리기 등록 및 동기 전달 |
| transaction | 쓰기와 일관된 스냅샷을 위한 트랜잭션 계약 |
| persistence | 데이터소스, JPA와 JDBC 트랜잭션 구성 |
| security | 요청 주체, 지점 접근 검사와 HTTP 오류 응답 |
| clock | UTC 시계와 시연용 가상 시계 |
| http | 모의 HTTP 통신, 응답 해석과 페이지 스냅샷 수집 |
| integration | 여러 업무에서 사용하는 출입 권한, 정비 및 안내 원본 조회 계약과 구현 |
| arrival | 지점 시간대에 따른 영업일 경계와 지점별 예약 행 잠금 |

domain은 프레임워크 없이 상태 전이와 금지 조건을 판정한다. application은 유스케이스와 트랜잭션을 조율한다. interfaces는 인증된 주체의 입력과 HTTP 응답을 변환하고 infrastructure는 SQL과 모의 HTTP 포트를 구현한다. 양쪽 어댑터는 서로 참조하지 않는다. 직접 호출 방향은 reporting → change 또는 readiness → dispatch → delivery → shared으로 제한한다. change와 readiness 사이 및 반대 방향은 발행된 사실을 구독한다. 다른 컨텍스트의 공개 application 타입만 사용한다. 각 Aggregate 저장소는 해당 컨텍스트에 둔다. 부트스트랩은 빈 결합만 맡는다. 실제 클래스는 [계층 검사](architecture-checks.md)로 확인하고 이벤트 의미와 잠금 순서는 리뷰한다.

화면의 의존 방향은 app → widgets → features → entities → shared다. 동급 기능은 상위에서 공개 API로 조합한다. [프론트엔드 검사](frontend-checks.md)에 따라 OpenAPI 변경 시 npm run api:generate로 src/shared/api/generated/를 갱신하고 api:check로 비교한다. shared/api에서 openapi-fetch와 Zod로 경계를 검사한다. 서버 전용 토큰과 판정 로직은 브라우저로 전달하지 않는다.

## 워크플로와 입실 검사의 실행 계약 (SC-57·AC-57)

WorkflowWorker에는 `reporting.application.WorkflowTasks`, ExecuteCheckCommandHandler에는 `readiness.application.CheckTasks`를 생성자로 주입한다. 두 계약 모두 `execute(task: Runnable)`만 제공한다. 업무 코드는 실행기를 만들거나 닫지 않고 주입된 메서드로 비동기 작업을 제출한다. 기존 워크플로 슬롯과 입실 검사의 출입 조회 대기 조건은 유지한다. 부모 스레드의 트랜잭션을 작업에 전달하지 않는다.

각 컨텍스트의 infrastructure가 작업마다 새 Java 21 가상 스레드를 실행하는 전용 실행기를 소유한다. 이름은 각각 `stayready-workflow-`, `stayready-check-` 뒤에 일련번호를 붙인다. 새 shared 모듈이나 컨텍스트 간 구현 의존성을 추가하지 않는다. 내부 실행기를 Executor 빈으로 노출하지 않고 Spring MVC의 applicationTaskExecutor 선택을 유지한다. 컨텍스트 종료 시 새 제출을 거부하고 진행 작업을 중단한 뒤 종료를 확인한다. 유예 시간과 재시작 후 업무 복구는 #270에서 다룬다.

검증 시 실제 HTTP 요청과 함께 워크플로 작업 본문, 출입 조회 본문에서 스레드 이름과 isVirtual()을 기록한다. 두 작업이 각 접두사의 가상 스레드에서 실행되고 MVC가 두 실행기를 사용하지 않는지 확인한다. SC-01의 준비 완료와 SC-07의 같은 단계 알림 1건을 대조한다. 별도 실행에서는 두 작업을 시작한 뒤 컨텍스트를 닫는다. 종료 반환 시 두 진행 카운터가 모두 0이고 보관한 두 계약 참조로 다시 제출하면 RejectedExecutionException이 발생하며 작업 본문 실행은 0건이어야 한다.

## MVC 요청 실행과 서버 수명 (SC-54·AC-54)

Java 21 내장 서버에서 application.properties의 spring.threads.virtual.enabled 기본값을 true로 두고 비교 환경에서만 false로 덮어쓴다. spring.main.keep-alive=true로 요청이 없는 동안에도 서버를 유지한다. 실행 방식은 서버 설정에서 선택하고 업무 처리기의 동기 호출과 트랜잭션 경계, HTTP 계약은 유지한다.

고정 시각에 실제 HTTP로 U04를 호출한다. 테스트 전용 MVC 관찰 지점에서 요청 스레드의 Thread.currentThread().isVirtual()을 기록한다. 비활성은 false, 기본 실행은 true여야 한다. 두 서버에서 SC-01의 A는 200 Detail과 준비 완료, 없는 예약은 404 Error가 일치해야 한다. 추가 명령은 0건이다. 요청을 멈춘 뒤 주기 작업의 실행 횟수가 증가하고 컨텍스트 종료 후 새 작업 시작 횟수는 증가하지 않는지 확인한다.

## 서버 설정의 단계별 검증 (#347)

기동 시 타입이 지정된 설정 객체에 일반 설정을 모은다. 먼저 아래 모드와 키의 오류를 모두 모아 검증하고 통과한 경우에만 #345의 SecretInitializer를 호출한다. 업무 서버의 STAYREADY_SECRET_SOURCE 누락은 오류다. 기본값은 키가 없을 때만 적용하며 공백·잘못된 자료형은 거부한다.

| 모드 | 필수 조건과 허용 범위 |
|---|---|
| 업무 서버 | STAYREADY_SECRET_SOURCE는 aws 또는 localstack이다. AWS_REGION은 `[a-z]{2}(-[a-z]+)+-[0-9]+`, STAYREADY_SECRET_ID는 공백이 아닌 문자열이다. localstack은 http://localstack:4566으로 고정한다. 주소 재지정과 평문 자격 주입은 허용하지 않는다. 모의 연동이 없으면 시스템 UTC 시계로 실행하고 모의 URL·가상 시각·제어 활성화는 거부한다. |
| 기본 Compose 및 #332 시뮬레이션 | 기본 구성에서는 시작 시각과 기준 시각을 동일한 UTC로 맞춰 실제 경과 시간을 반영하고 두 지점의 모의 원본을 제공한다. 사건 생성기와 제어 API는 끈다. localstack과 SIM_NETWORK=compose를 명시한다. MYSQL_HOST=database, MYSQL_PORT=3306과 E2E_CLOCK·E2E_URLS가 필수다. [내부 주소](../simulator/compose.md)대로 pms·housekeeping·access·messaging은 각각 http://simulator:8101부터 8104까지, app은 http://backend:8080만 허용한다. |
| 로컬 E2E | [실행기](../tools/e2e/stack.py)가 명령행에 STAYREADY_SECRET_SOURCE=test와 server.address=127.0.0.1을 모두 지정하고 실제 바인딩 설정도 일치해야 한다. MYSQL_HOST는 localhost 또는 127.0.0.1이다. SIM_NETWORK는 생략하고 [테스트 구성](../tests/e2e/conftest.py)의 E2E_CLOCK·E2E_URLS와 MYSQL_PWD·E2E_TOKENS를 사용한다. 다섯 URL은 http://127.0.0.1과 1~65535의 명시적 포트만 허용한다. |
| 독립 테스트 | 테스트 클래스패스의 stayready-unit-test.marker가 있고 시크릿 소스를 지정하지 않은 경우에만 독립 빈 검사와 DB 없는 기동을 허용한다. 필요한 자격과 시계는 테스트별 모의 설정으로 제공한다. 업무 서버에서 환경 변수만으로 이 경로를 선택할 수 없다. |

- DB를 사용하는 모드는 MYSQL_HOST·MYSQL_USER에 공백 없는 문자열, MYSQL_PORT에 1~65535의 정수, MYSQL_DATABASE에 `[A-Za-z0-9_-]+`를 요구한다. MYSQL_POOL_*는 SC-55의 네 기본값과 범위, 최소 유휴 수 ≤ 최대 연결 수를 적용한다. 네 서비스의 HTTP_*_MAX_CONCURRENT와 HTTP_*_PERMIT_TIMEOUT_MS는 SC-56의 기본값과 범위를 따른다.
- E2E_CLOCK은 UTC 오프셋이 있는 ISO 8601 시각이다. E2E_URLS는 위 다섯 키가 한 번씩 있는 단일 JSON 객체다. 사용자 정보·경로·쿼리·조각을 허용하지 않는다. E2E_CONTROL_ENABLED는 0 또는 1이며 기본 0이다. 1은 로컬 E2E와 독립 테스트에만 허용한다. stayready.workflow.enabled는 true 또는 false다. 모의 연동 시 기본 true이며 비연동 시 스케줄러를 등록하지 않고 명시적인 true를 거부한다.
- 마지막으로 #345가 검증한 자격 또는 명시적 E2E 입력에서 DB 비밀번호와 both, 모의 연동 시 worker·pms·housekeeping·access·messaging을 확인한다. 제어 사용 시 worker가 필요하다. 비어 있거나 중복된 토큰은 거부한다. 원격 조회를 반복하지 않는다. 실패 시 단계·키 이름·수정 사유만 보고하고 원문과 예외 상세는 숨긴다. DB 풀·스케줄러·업무 요청 처리 전에 실패로 종료한다. 정상 기동 후 SC-11의 지점 조회, SC-36의 접근 제한, SC-41의 발신자 인증을 회귀 검사한다.

## 시간과 원본

시연 기본값은 설정으로 주입한다. 매 60초와 지점 자정에 당일 입실을 다시 읽는다. 가상 시계로 즉시 실행할 수도 있다. 원본 성공 관측 후 PMS·정비·출입·안내 각각 120초 이상이면 해당 근거는 unknown이다. 조회 실패도 즉시 unknown으로 표시하며 이전 성공 시각을 유지한다. 읽기 시점에도 만료를 반영한다. 동일 스냅샷의 모든 페이지를 읽고 만료나 식별자 변경 시 부분 목록을 버리고 첫 페이지부터 한 번 다시 읽는다. 다시 실패하면 다음 검사까지 보류한다.

숙박은 지점 현지 입실일부터 퇴실일 직전까지다. 유효한 당일 예약, 매일 단독 사용 가능한 동일 객실, 청소와 검수 완료, 현 배정 권한 준비와 이전 권한 정리, 현 배정 안내 성공이 모두 met일 때만 준비 완료다. 확인된 위반은 unmet이다. 정비 지연은 입실까지 2시간 이상이면 일반 대기, 30분 초과 2시간 미만이면 주의, 30분 이하면 긴급이다. 이미 안내한 객실 고장은 즉시 긴급이다. 주의·긴급 알림은 문제와 단계별 한 번이며 해결 뒤 재발에 새 문제 ID를 발급한다.

## 서버 기동 시 시크릿 조회 (#345)

[기본 Compose](../compose.yaml)의 database·backend·frontend와 #332 시뮬레이션에 같은 로더를 적용한다. #347은 조회 전 일반 설정과 조회 후 모드별 필수 값을 검사한다. 업무 기동에는 STAYREADY_SECRET_SOURCE(localstack 또는 aws), AWS_REGION, STAYREADY_SECRET_ID가 필요하다. 누락으로 테스트 모드를 선택하지 않는다. DB 주소·포트·이름·사용자는 일반 설정에 둔다.

- backend는 localstack 연동 시 내부 `http://localstack:4566`과 모의 고정 자격만 사용한다. 호스트 AWS 설정, 외부 주소 재지정, 장애 시 AWS 전환과 포트 공개를 허용하지 않는다. LocalStack 컨테이너 한 개에서 [초기화 훅](../tools/local_secret.py)을 `/etc/localstack/init/ready.d/local_secret.py`로 읽기 전용 마운트한다. 훅은 `http://127.0.0.1:4566`으로 가상 시크릿을 멱등 등록한다. DB 비밀번호는 기존 MySQL 볼륨과, both 토큰은 Next.js 서버와 일치시킨다. 초기화 성공과 MySQL 준비 뒤 backend를 시작한다. backend에 MYSQL_PWD·E2E_TOKENS를 주입하지 않는다.
- #384·428에서 LocalStack 상태 검사는 내부 `GET /_localstack/health`에서 Secrets Manager 준비를 확인하고 `GET /_localstack/init/ready`에서 초기화 완료와 `local_secret.py`의 `SUCCESSFUL` 상태를 확인한다. 훅이 누락되거나 실패하면 정상으로 판정하지 않는다. simulator와 backend 모두 localstack의 `service_healthy`를 기다린다. 상태 검사에서 Secrets Manager API를 호출하지 않는다.
- SC-11·36·41에서 초기화 작업의 기존 값 조회와 생성·갱신은 서버 조회와 구분한다. 정상 기동마다 SecretInitializer가 GetSecretValue를 한 번 호출하고 검증한 설정을 프로세스 종료까지 사용한다. 조회나 검증이 최종 실패하면 기동을 차단한다.
- 격리 환경에서 초기화와 서버 기동을 단계별로 실행해 작업명·시각·건수만 기록한다. 기동 후 유휴와 지점 조회 중 각각 60초 이상 상태 검사를 유지해 추가 호출 0건을 확인한다. backend만 재시작해 같은 조건을 다시 확인한다. LocalStack만 재시작하면 훅이 Compose 입력값을 다시 등록한다. 실행 중인 서버의 추가 조회가 없고 정상 상태 복귀 후 서버를 재시작하면 지점 목록과 기존 DB 데이터가 유지되는지 확인한다.
- aws는 SDK 기본 자격 증명 체인과 실행 역할로 지정한 시크릿의 secretsmanager:GetSecretValue 권한만 사용한다. 이번 검증은 실제 AWS 호출 없이 LocalStack과 모의 로더로 한정한다.
- test는 전용 테스트 구성에서 명시적으로만 선택한다. 독립 테스트의 모의 로더와 [E2E 실행기](../tests/e2e/conftest.py)의 MYSQL_PWD·E2E_TOKENS 주입은 이 경계에 한정한다. 업무 서버는 환경 변수만으로 test로 전환할 수 없다. DB 없는 기동은 명시적 독립 테스트만 허용한다.

SecretString은 `{"dbPassword":"mock-password","tokens":{"both":"mock-operator"}}` 형태의 JSON 객체다. dbPassword와 각 토큰은 공백뿐인 값을 허용하지 않는 문자열이다. 중복 키, 미등록 역할, 역할 간 같은 토큰을 거부한다. 기본 구성은 both, 모의 서비스 연동 시 추가로 worker·pms·housekeeping·access·messaging이 필수다. 제어 기능에도 worker가 필요하다. operator·empty·evaluator·limited-evaluator는 기존 ApiAccess의 접근 범위를 유지한다.

데이터소스와 인증·HTTP 빈 생성 전에 현재 버전을 한 번 읽어 검증한다. MySqlConfiguration은 dbPassword, ApiAccess는 tokens, HttpServiceClient와 LocalControlController는 같은 worker를 사용한다. 요청마다 다시 읽지 않는다. 없는 ID, 접근 거부, 잘못된 JSON·필드는 즉시 중단한다. 연결 장애 등 일시 오류만 최초 포함 최대 3회, 전체 10초 이내에 제한한다. 실패 시 준비 상태로 전환하지 않고 단계·키 이름·사유 분류만 출력한다. 원문·민감한 예외·토큰을 로그나 응답에 넣지 않으며 평문이나 기본값으로 대체하지 않는다.

2T에서 조회 횟수와 실패별 준비 상태를 확인한다. 모의 토큰 교체 후 backend만 재시작하면 새 값만 유효하고 전체 재기동 시 기존 DB가 유지되어야 한다. SC-11·36은 Next.js 경유 U01 서울·부산, 무인증 401과 제한 계정의 지점 거부 403을 [지점 검사](../tests/e2e/test_operator.py)와 대조한다. SC-41은 [웹훅 검사](../tests/e2e/test_webhooks.py)로 무자격 401과 타 발신 경로 403을 확인한다.

## MySQL 연결 예산과 포화 복구 (SC-55·AC-55)

shared.persistence의 MySqlConfiguration이 MYSQL_HOST가 있는 환경에서 조회와 워커가 공유할 HikariCP를 만든다. 환경 변수가 없을 때만 기본값을 사용한다. 빈 값, 정수가 아닌 값, 범위 위반은 풀을 열기 전에 설정 오류로 거부한다.

| 환경 변수 | 기본값 | 허용 정수 |
|---|---|---|
| MYSQL_POOL_MAX_SIZE | 10 | 1~2147483647 |
| MYSQL_POOL_MIN_IDLE | 설정된 최대 연결 수 | 0~최대 연결 수 |
| MYSQL_POOL_CONNECTION_TIMEOUT_MS | 30000 | 250~2147483647 밀리초 |
| MYSQL_POOL_MAX_LIFETIME_MS | 1800000 | 30000~2147483647 밀리초 |

인스턴스별 최대 연결 수의 합은 DB 연결 한도에서 타 서비스와 관리 예비분을 뺀 값 이하여야 한다. 가상 DB 한도 50개 중 타 서비스 20개, 예비 10개를 제외하면 동시 인스턴스 2개에 각각 10개를 배정할 수 있다. 교체 중 동시 실행되는 인스턴스도 포함한다.

기본 환경과 최대 2개·최소 0개·획득 500ms·수명 60000ms 환경에서 풀 적용값을 대조한다. 최대 2개에 최소 3개는 기동을 거부한다. 두 연결을 점유한 채 SC-01 조회와 SC-07의 14:00:01 정비 검사 워커를 동시에 실행한다. 풀 총량은 2개 이하이고 획득 기한이 지나면 호출자에게 실패를 전달한다. 실패한 작업의 판정과 성공 이력을 쓰지 않는다. 연결 반환 후 같은 서버에서 조회와 검사를 다시 실행해 준비 완료 A와 정비 지연 예약의 주의 알림 1건을 확인한다. 동일 단계 재검사 시 알림은 늘지 않는다.

## 트랜잭션과 상태 전이

지점별 예약의 직렬화가 필요하면 `shared.arrival.application.ArrivalLock`을 사용한다. JDBC 구현은 두 식별자의 공백을 거부하고 해당 지점의 예약 행을 `SELECT ... FOR UPDATE`로 잠근다. 행이 없으면 작업을 호출하지 않고 null을 반환한다. 기존 쓰기 트랜잭션에 참여하며 요청이 실패하면 같은 트랜잭션의 변경을 함께 롤백한다. 공통 `Transactions`는 쓰기와 스냅샷만 제공한다.

외부 호출은 DB 잠금 밖에서 한다. 공통 잠금 순서는 arrival → 변경 건 → 작업 → 시도다. 같은 예약의 경합은 arrival 행을 먼저 잠그고 각 소유 포트가 같은 로컬 트랜잭션에 참여한다. 트랜잭션을 넘는 후속 처리는 outbox로 연결한다.

1. 수동 검사 접수는 권한과 부모 경로를 확인한 뒤 지점·예약·요청 키의 기존 결과를 먼저 찾는다. 취소 뒤에도 기존 Location은 재사용한다. 새 검사만 대상 여부를 검사하고 check_generation 증가와 pending 삽입을 함께 커밋한다. 이벤트·주기·최종 검사도 같은 세대를 쓴다.
2. 원본 조회 뒤 다시 잠가 세대와 예약·배정 버전을 비교한다. 후속 검사가 시작됐으면 이전 것은 superseded와 대체 ID만 남긴다. 버전이 바뀌면 새 검사를 요청하고 낡은 효과를 금지한다. 최신 검사만 관측·판정·후속 사건을 함께 커밋한다. 검사 실행 자체의 실패는 failed이며 판정에 미확인이 있는 정상 실행은 completed일 수 있다.
3. 중복·부분·미배정·고장은 review를 시작한다. 안내 후 고장은 승인 전에도 회수를 예약한다. 동일 등급과 전 기간 가용성 및 현재 정비 적격성을 확인한다. 후보 없음과 조회 불가는 구분하고 재조회 시 폐기 ID를 재사용하지 않는다.
4. 승인 시 부모 소속을 검증하고 동일 승인 재생은 200으로 복원한다. 새 승인만 최신 원본을 확인한다. 일시 조회 실패는 503으로 제안을 보존한다. 잠금 후 선행 승인과 버전을 재확인해 경쟁 패자·선점·버전 충돌은 409, 승자는 승인과 PMS 작업 예약을 함께 저장해 201을 반환한다. 승인 전 배정 명령은 없다. PMS가 뒤늦게 거부하면 승인 사실을 남기고 제안을 폐기해 다시 추천한다.
5. awaiting-confirmations에서 새 배정 확정과 이전 권한 전부 회수 또는 대상 없음 확인이 모두 필요하다. 도착 순서에 관계없이 preparing-access에서 새 권한을 한 번 준비한다. 성공 뒤 dispatching-notice에서만 변경 안내를 보낸다. 단독 안내 복구와 동일한 발송 키를 쓴다.
6. 발송 성공은 rechecking으로 이어진다. 최종 판정 구독자는 최신 세대와 last_applied_generation, 배정 버전, 발송 기록 ID를 대조한다. 최신 유효 검사만 다섯 조건 충족 시 completed로 닫는다. 검수 철회는 blocked, 이를 대체한 최신 검사 실행 실패는 재검사 대기다. 같은 발송 근거로 다시 검사한다. PMS 성공 복원 중 더 새 배정을 발견하면 blocked와 assignment-superseded를 유지한다.
7. 취소 커밋은 변경 건을 cancelled로 바꾸고 미인계 작업과 예약된 재시도를 중단한다. 인계 직전 같은 잠금 아래 취소·세대·배정·작업의 유효성을 재검사하고 인계를 커밋한다. 인계가 먼저라면 외부 실제 결과는 이력에 남기되 취소 뒤 후속 명령은 만들지 않는다.

## 외부 I/O와 데이터베이스 경계 (#272)

backend/src/main/kotlin/stayready 기준으로 외부 호출은 DB 연결과 행 잠금을 반환한 뒤 수행한다. shared/persistence/infrastructure/JdbcTransactions.kt의 write와 snapshot은 기존 트랜잭션에 참여할 수 있으므로 호출자까지 확인한다. shared/arrival/infrastructure/JdbcArrivalLock.kt는 쓰기 트랜잭션에서 지점·예약별 arrival 행을 FOR UPDATE로 잠근다.

| 경로 | 외부 호출과 최종 쓰기 |
|---|---|
| 입실 검사 · SC-42 | ExecuteCheckCommandHandler.collect가 PMS·정비·출입·메시지를 조회한 뒤 tx.write에서 지점 시간대와 예약을 잠근다. FinishCheckCommandHandler와 ReadinessCase.finish가 pending 여부, 검사 세대, 예약·배정 버전을 재검증한다. 취소는 excluded, 뒤늦은 판정은 superseded로 처리한다. |
| 승인 · SC-03 | ApproveRoomCommandHandler가 기존 승인 여부를 읽고 collect에서 예약·후보 원본을 확인한다. 예약 잠금 후 대상을 재조회하고 승인 이력·객실·버전·취소 상태를 대조한다. 선점과 버전 불일치 시 배정·안내는 0건이다. |
| 최초 인계 · SC-04·06 | ClaimOperationCommandHandler가 상위 트랜잭션 부재를 검사한다. 첫 쓰기에서 상태를 읽고 트랜잭션 종료 후 prepare로 외부 근거를 수집한다. 두 번째 쓰기에서 OperationRepositoryImpl.findOperationByKey가 예약, 해당 변경 건, 작업, 시도 순으로 잠근다. Operation.claim이 원래 상태와 기한을 비교하고 send가 허용 여부와 로컬 eligible을 재확인한다. 인계 커밋 후 ExecuteOperationCommandHandler.submit이 PUT을 보낸다. |
| 응답 유실 복구 · SC-04·05·44 | ExecuteOperationCommandHandler.recover는 잠금 밖에서 작업 GET과 안내 원본을 조회한다. 회수 미확인 중 신규 권한·안내를 보류한다. 기존 성공은 재사용한다. 최초 미접수 또는 직전 시도의 재시도 가능 실패에만 재인계를 검토한다. ResubmitOperationCommandHandler와 Operation.resubmit이 조회 상태·선점 시각·시도 번호·현재 유효성을 잠금 아래 재검사한다. RecordOperationCommandHandler는 활성 시도 번호가 같을 때만 결과를 반영한다. |
| 취소·발행 · SC-06·44 | CancelReservationCommandHandler가 예약 잠금 아래 취소 버전을 확인하고 변경 건과 예약 작업의 취소를 이벤트로 전달한다. 취소 선행 시 신규 인계는 0건이다. 인계 선행 시 실제 결과를 기록하고 후속 명령을 차단한다. JdbcEventStore.publish는 원본 변경과 Outbox 삽입을 한 트랜잭션으로 확정한다. 롤백 시 둘 다 남지 않는다. 재평가 키 재생은 동일 Location을 유지하고 취소 뒤 새 키는 404다. |

모의 HTTP 응답을 지연시킨 시점에 전용 테스트 환경의 Hikari 활성 연결 수를 기준값과 비교한다. 별도 연결에서 해당 예약·변경·작업·시도 행을 FOR UPDATE NOWAIT로 잠근 뒤 롤백한다. 입실 검사 부모와 출입 조회 자식 스레드에서 각각 TransactionSynchronizationManager.isActualTransactionActive()를 기록한다. 부모 트랜잭션의 자식 스레드 전파를 전제로 삼지 않는다. 자식에서 DB 작업이 필요하면 해당 작업의 경계를 별도로 정한다. 정적 코드 검토만으로 연결·잠금 점유 여부를 확정하지 않는다.

## 전달과 복구

원본 변경과 event_outbox를 같이 커밋한다. 롤백은 발행 0건이다. 웹훅은 자격·발신 경로·종류·필수 필드를 검증한 뒤 발신자와 eventId로 event_inbox에 영속화하고 커밋 후 응답한다. 같은 내용은 재접수로 처리하고 다른 내용은 충돌로 거부한다. 구독자별 subscriber_receipt와 업무 효과 및 다음 발행을 한 트랜잭션으로 묶는다. ACK 유실은 같은 사건으로 재전달하며 미처리 구독자만 재개한다. 원본별 구버전은 상태에 반영하지 않고 버전 없는 사실은 원본을 다시 읽는다.

**구독자별 Inbox 재시도 (SC-53·AC-53).** Wiki DDL 적용 후 [재시도 테이블](../contracts/events/inbox-retry.sql)을 생성한다. delivery의 JdbcEventStore는 consumeNext, consumeReadiness, pending(subscriber, now)에서 구독자·발신자·이벤트 ID별 성공, 격리, 다음 시각 미도달 건을 건너뛴다. 웹훅 consume은 수신 행을 잠근 뒤 같은 조건을 다시 검사한다. 준비 단계는 별도 범위이며 웹훅 apply 실패에는 동일한 재시도 정책을 적용한다. 예약 A 처리 중 예외가 나면 성공 기록과 업무 효과를 롤백한다. 별도 트랜잭션에서 수신 행을 잠그고 성공 기록이 없으며 선택 당시 재시도 상태가 유지된 경우에만 실패를 저장한다. 예약 B와 다른 구독자의 A는 각각 독립적으로 진행한다.

가상 시각 T에 처음 실패하면 T+1초, 재실패하면 두 번째 실패 시각에서 2초 뒤로 예약한다. 정각부터 선택하며 세 번째 실패는 quarantined_at을 기록하고 다음 시각을 비운다. 재시작해도 이 상태와 횟수를 유지한다. 원인 해소 후 운영 담당자는 확인한 격리 시각까지 일치하는 한 건만 다음 SQL로 해제한다.

```sql
DELETE FROM subscriber_retry
WHERE subscriber = ? AND producer = ? AND event_id = ? AND quarantined_at = ?;
```

기존 소비 경로가 원본을 다시 선택한다. 업무 처리기는 최신 버전을 재확인해 구버전의 상태 변경과 명령 발행을 생략한다. 정상 처리와 구버전 무시 모두 성공 기록과 재시도 행 삭제를 함께 확정한다. 원본과 성공 기록은 수동 해제 대상에서 제외한다.

작업 키는 지점·예약·종류와 기준 버전, 필요 시 회수 대상 ID 또는 문제 ID와 단계까지 구분한다. 배정 변경은 승인한 제안과 기대 예약 버전, 권한과 안내는 해당 배정 버전에 묶는다. 동일 키 PUT은 기존 결과를 복원한다. 웹훅 성공 뒤 늦은 pending 응답은 성공을 되돌리지 않는다.

- 응답 유실은 결과 불명으로 두고 5초 후 상태 GET을 실행한다. 대기·조회 장애는 60초마다 다시 조회한다. 미접수가 확정될 때만 같은 키로 재전송한다. 안내는 발송 원본과 작업 모두 미접수여야 한다.
- 확정 일시 실패에만 직전 실패 후 10초, 30초, 60초에 순서대로 번호 1~3을 허용한다. 매번 직전 시도와 취소 상태를 확인한다. 영구 실패·상한 도달은 자동 재시도를 멈추고 사유를 표시한다. 성공 뒤 최신 상태를 재검증한다.
- 웹훅 미확인 전송은 10초, 30초 이후 60초마다 원래 ID로 재개한다. 모든 간격은 주입한 시계 기준이다. 명령 재시도 횟수와 전달 재개 횟수는 별개다.

## 외부 서비스별 호출 제한 (SC-56·AC-56)

shared.http의 HttpServiceClient는 인스턴스 안에서 서비스별로 하나씩 허가 풀을 관리한다. 같은 서비스의 조회와 명령은 지점과 작업 종류에 관계없이 한도를 공유한다. 환경 변수의 `<SERVICE>`는 PMS, HOUSEKEEPING, ACCESS, MESSAGING 중 하나다. `HTTP_<SERVICE>_MAX_CONCURRENT`는 1 이상인 Int로 기본 8개, `HTTP_<SERVICE>_PERMIT_TIMEOUT_MS`는 0 이상인 Int로 기본 500ms다. 0ms는 즉시 획득만 허용한다. 미지정 시만 기본값을 쓰고 잘못된 값은 시작 시 거부한다. 이 값은 모의 환경의 초기 설정이다.

요청을 준비한 뒤 send 전에 허가를 기다린다. 대기 기한은 HTTP 시간 제한 5초와 분리한다. 획득 실패 시 전송하거나 허가를 반환하지 않는다. 획득했다면 응답 본문 수신이 끝나거나 예외·취소로 호출이 끝날 때 finally에서 한 번만 반환한다. 인터럽트는 호출 스레드에 복원한다.

ServiceClient.exchange의 동기 반환형은 유지한다. ServiceResponse에 기본 null인 notSentReason을 추가한다. 다음 구분은 내부에서만 사용하며 운영 API 상태 코드를 변경하지 않는다.

| 관찰 지점 | 전달 결과와 후속 처리 |
|---|---|
| 허가 대기 만료 또는 대기 중 인터럽트 | 내부 ServiceResponse의 status는 0, body는 빈 문자열, notSentReason은 각각 permit-timeout 또는 permit-interrupted다. HttpCommandGateway는 PUT이면 CommandReply.NotSent(reason)으로 변환한다. 기존 복구 대기 상태 unknown에 해당 미전송 사유를 보존한다. 외부 실패로 시도 번호를 올리지 않는다. |
| 조회 허가 실패 | 조회 불가로 처리한다. 명령 이력 GET은 CommandReply.Unknown이다. 미접수나 예약 없음으로 판단하지 않는다. |
| send 진입 후 응답 유실·중단 | null을 CommandReply.Unknown으로 변환한다. PUT은 response-lost로 기록하고 동일 작업 이력과 안내 원본을 확인한다. 성공 확인 후 재전송하지 않는다. |

미전송과 결과 불명 모두 기존 복구 경로에서 조회 후 재인계 조건과 취소 여부를 다시 검사한다. 네 모의 서비스 각각에 서로 다른 상한과 기한을 적용하고 한 곳씩 응답을 지연시킨다. 다른 세 곳의 완료 시점, 포화 서비스의 최대 동시 호출 수, 대기 실패 요청의 접수 0건, 예외와 취소 뒤 상한까지 재획득을 대조한다. SC-05의 변경 안내 누적 1건과 SC-06의 취소 후 신규 인계 0건을 함께 확인한다.

## 검증 지점

[시나리오 표](scenarios.md)의 같은 번호 SC·AC 행에서 가상 입력과 금지 동작을 가져온다. 아래 U·H는 Wiki E2E-REST, S·B·C는 E2E-Service-API의 식별자다. 응답과 MySQL 커밋, 모의 서비스의 실제 효과를 함께 검사한다.

| 사례 | 입력 변화 | 관찰 지점 |
|---|---|---|
| TC-01, TC-09, TC-15 | 기본 A와 조건 하나씩 제거 | U04와 condition_observation 다섯 행 |
| TC-02, TC-04, TC-18, TC-27 | 고장 또는 배정 문제, 한쪽 확정 지연 | U06·U09와 B02~05 순서 및 차단 중 효과 0건 |
| TC-03, TC-21, TC-32, TC-50 | 승인 전후 선점·검수 철회·503 | U09·U10, proposal_approval과 B02 횟수 |
| TC-05, TC-12, TC-26, TC-28 | 응답 유실·일시 실패·중복 | C01~06과 operation_attempt 번호, 실제 성공 수 |
| TC-06, TC-23, TC-29 | 인계 전후 취소와 늦은 변경 | H01·U05와 인계 시각, 추가 명령 0건 |
| TC-07, TC-34 | 가상 시간 경계와 재발 | U04·B06, 문제별 단계와 수신 담당자 |
| TC-08, TC-16, TC-20, TC-48 | 부적격 후보·숙박일 누락·정비 장애 | S02~04와 U06의 후보 및 보류 사유 |
| TC-10, TC-13 | 누락·만료·자정 전후 | B01·U02~04의 대상과 마지막 성공 시각 |
| TC-11, TC-24, TC-36 | 타 지점과 동명 객실 | U01~06·U11 접근 범위와 타 지점 변경 0건 |
| TC-14, TC-39, TC-41 | 웹훅별 정상·거부 | H01~04의 수신 기록과 판정, 거부 시 DB 무변경 |
| TC-17, TC-22, TC-37, TC-43 | 버전 변경·목록 만료·발송 상태 | S01~06 완주와 B03~05 중복 방지 |
| TC-19, TC-35, TC-45 | 취소·문제 시각·분모 0 | U11과 evaluation_metric·evaluation_case를 인수 정책의 독립 검산값과 비교 |
| TC-25, TC-31, TC-42, TC-49 | 검수 철회·세대 역전·배정 교체 | U06·U08의 단계와 세대, 발송 누적 건수 |
| TC-30, TC-44, TC-47 | 같은 키·다른 키·취소 뒤 재생 | U07·U08 Location과 대체 ID, 후속 작업 수 |
| TC-33, TC-40 | 롤백·ACK 유실·구독 중단 | outbox·inbox·구독자별 처리 기록과 효과 횟수 |
| TC-38, TC-46 | 인계 상태와 성공 웹훅 선행 | U05·U06과 작업 상태의 비가역 성공, 중복 효과 0건 |

## 내부 Outbox 복구 (SC-51·52, REQ-08)

delivery의 JDBC 저장소는 Wiki DDL에 [격리 사유 컬럼 추가 SQL](../contracts/events/outbox-quarantine.sql)을 한 번 적용한 스키마를 사용한다. 기존 행은 NULL이다. readiness와 room-change 발신 건 중 delivered_at과 quarantine_reason이 모두 NULL이고 next_attempt_at이 가상 현재 시각 이하인 행만 자동 선택한다. 수신과 전달 완료는 같은 트랜잭션으로 확정한다. 성공과 동일 내용 재접수는 delivered_at을 기록하고 격리 사유를 지운다. 매 시도마다 delivery_attempts를 한 번 누적한다.

- AC-51에서 같은 발신자와 ID의 다른 본문을 만나면 즉시 ID_CONFLICT로 격리한다. 두 원본 모두 유지하고 다음 호출에서 다른 예약의 정상 건이 수신되는지 확인한다.
- AC-52에서 수신 직후 일시 오류가 나면 트랜잭션 전체를 롤백한다. 별도 쓰기에서 선택한 키와 시도 횟수, 미전달 및 격리 상태가 그대로일 때만 실패를 반영한다. 첫 실패는 1초 뒤, 둘째 실패는 2초 뒤로 예약하고 셋째 실패는 RETRY_EXHAUSTED로 격리한다. 가상 시각 T에서 시작해 T+1초와 T+3초 각각의 1µs 전과 정각에 수신 여부와 누적 횟수를 대조한다.

운영 담당자는 발신자와 ID로 Outbox의 사유·시도 횟수·원본과 Inbox의 기존 수신을 대조한다. 원인 조치 후 내부 저장소의 `JdbcEventStore.retryQuarantined(producer: String, eventId: String, now: Instant): Boolean`을 호출한다. 전달 성공 시에만 true를 반환한다. 해당 격리 행만 잠가 같은 봉투로 수신 절차를 한 번 실행한다. 충돌이 지속되거나 재실패하면 격리를 유지한다. 이미 전달된 행은 재실행하지 않는다. 원본 삭제, 새 ID 발급, 외부 명령 호출은 허용하지 않는다. HTTP와 이벤트 형식은 유지한다.

## Compose 시뮬레이션 계약 (#328)

[기본 구성](../compose.yaml)은 프로필 없이 예제 하나만 실행한다. `docker compose up`으로 database, localstack, simulator, backend, frontend를 기동한다. 두 서비스에 동일한 UTC 기준과 시작 시각을 전달해 시차를 0으로 유지한다. 일반 실행은 시계 파일과 configure 작업을 사용하지 않는다. 테스트 구성에서만 configure가 설정을 검증하고 모드별 기준 시각을 보존한다. 자동 사건은 0건이다. [로컬 E2E](../tests/e2e/README.md)는 [Python 시뮬레이터](../simulator/README.md)를 별도로 실행한다.

### 생성기 재시작과 일시정지 (#433)

random과 chaos에서는 생성기 프로세스 하나를 한 번의 실행으로 본다. 같은 프로세스에서 일시정지 후 재개하면 실행 ID, 다음 사건 순번, 남은 생성 한도가 유지된다. 생성기를 재시작하면 기존 DB 원본은 유지되며 새 실행 ID를 발급하고 사건 순번을 1부터 시작한다. `EVENT_MAX_COUNT`와 분당 제한은 실행별로 적용한다. 같은 시드와 시각 설정에서는 이전 실행과 예정 시각이 겹칠 수 있다.

SC-06·39·40 검증에서는 생성 간격과 `EVENT_MAX_COUNT`를 각각 1초와 1건으로 설정한다. 첫 사건 처리 후 일시정지와 재개로는 새 계획이 생기지 않아야 한다. 생성기만 재시작하고 대상이 남아 있으면 새로운 `runId`에서 `sequence=1`인 계획이 한 건 더 나올 수 있다. 실행별 계획과 실제 원본 커밋을 분리해 확인한다.

### 모드와 기동 순서

격리된 테스트에서만 `-f compose.yaml -f tests/compose.simulation.yaml`을 사용해 seed와 event-generator를 추가하고 `SIM_MODE`에 demo, random, chaos 중 하나를 지정한다. 여러 모드, 알 수 없는 모드, 잘못된 설정은 시작 전 검증에서 항목명과 사유를 알리고 실패로 종료한다. 이때 DB 초기화·사건·웹훅은 모두 0건이다.

- demo는 p1의 당일 16시 입실 A가 1203호 안내를 받은 상태에서 15:30에 고장 한 건만 요청한다. 1205호는 숙박 기간 내내 사용 가능한 동일 등급의 검수 완료 객실이다. 15:31 추천 뒤 운영자의 U09 승인을 기다린다. 자동 승인과 승인 전 PMS 배정 변경은 0건이다. SC-02에서는 15:32 승인 후 15:33 배정과 이전 권한 회수를 양쪽 순서로 확인한다. 둘 중 하나라도 미확인이면 신규 권한·안내는 0건이다. 새 권한 준비 후 안내 1건과 15:34 재검증 완료를 U04·U05·U06에서 대조한다.
- random은 유효한 원본 변경만 반복한다. chaos는 같은 생성 규칙에 아래 장애만 추가한다. 기본·demo·random에서 장애 주입은 꺼진다. 생성기는 대상과 시점을 선택해 simulator에 요청한다. 업무 테이블 쓰기, 가짜 성공 웹훅 전송, 운영자 승인은 금지한다.
- 설정 검증 → MySQL 준비 → 스키마와 시드 검증 → 네 모의 API 및 서버 준비 확인 → 생성기 순으로 진행한다. 어느 단계든 실패하면 생성기를 시작하지 않는다. 초기화는 별도 격리 데이터에 명시적으로 수행하며 일반 종료는 데이터를 지우지 않는다.
- 기존 127.0.0.1 E2E 경로를 유지한다. Compose 전용 허용 목록은 내부 서비스명과 포트 쌍으로 제한한다. DB와 제어 API는 호스트에 노출하지 않는다. 운영자·worker·각 발신자의 모의 자격을 분리한다.

### Compose 연결과 검증 범위 (#332)

일반 실행은 기동과 종료에 동일한 서비스 집합을 사용한다. 이전 버전의 프로필 컨테이너가 남아 있으면 대상 프로젝트를 확인하고 한 번만 `docker compose down --remove-orphans`로 정리한다. 볼륨 삭제 옵션은 사용하지 않는다.

SC-01·11은 같은 프로젝트에서 예약 변경 후 `docker compose down`과 `docker compose up`을 두 차례 이상 반복한다. 종료 후 컨테이너와 기본 네트워크가 남지 않고 재기동 후 모든 상시 서비스가 새 네트워크 ID로 연결되는지 확인한다. SC-13·14·39 검사는 별도 프로젝트명으로 실행하고 종료할 때도 같은 프로젝트명과 구성 파일 두 개를 지정한다. 전후 일반 예제의 예약과 처리 이력을 대조한다.

1. 모드·시각·규모·생성 한도를 검증한 뒤 DB 초기화를 허용한다. 기본 실행의 mysql-data는 그대로 유지한다. 시뮬레이션은 프로젝트에 귀속된 별도 저장 공간을 사용하고 다른 모드의 기존 데이터를 덮어쓰지 않는다. 외부 볼륨·쓰기 가능한 호스트 바인드·호스트 네트워크를 사용하지 않는다.
2. 시뮬레이션 모드에서는 MySQL 준비 후 [가상 데이터 초기화](../simulator/seed.md)를 한 번 적용한다. LocalStack 내부의 #428 초기화 훅이 DB와 일치하는 비밀번호, Next.js용 both와 모의 연동용 worker 및 각 발신자 토큰을 등록한다. backend에는 평문 자격을 전달하지 않는다. 초기화 실패 시 의존 서비스의 기동을 중지한다.
3. #347의 SIM_NETWORK=compose와 [고정 내부 주소](../simulator/compose.md)를 사용한다. 시드와 자격 준비 후 simulator의 네 API와 backend를 준비하고 frontend는 backend 준비 후 시작한다. 시뮬레이션 전용 서비스와 DB는 호스트에 포트를 공개하지 않는다. 기본 simulator는 실제 경과 시간을 사용하고 제어 API를 비활성화한다.
4. 시뮬레이션에서만 event-generator를 포함한다. #332는 준비 조건과 실행 모드·시드·시각·한도의 전달까지 검증한다. 준비 전에는 사건을 보내지 않으며 준비 후에도 미구현 계획을 성공 로그로 대신하지 않는다. #334가 무작위 계획과 생성, #336이 고정 데모, #337이 장애 주입을 구현한다.

일반 실행에서 새 mysql-data를 초기화할 때는 지점 등록 직후 예제 SQL을 실행한다(#385). 일반 실행에만 적용하고 demo·random·chaos DB에는 넣지 않는다. 한 번 읽은 UTC 시각을 서울 현지 날짜(+09:00)로 환산해 p1·p2 각각 당일 준비 완료와 미준비 예약을 한 건 이상 만든다. 입실 일시는 UTC, 입실 날짜는 지점 현지 날짜로 저장한다. 객실과 예약, 최신 검사 결과는 일관된 상태로 한 트랜잭션에서 저장하며 외부 명령이나 이벤트를 발행하지 않는다. 기존 예약의 날짜와 상태는 변경하지 않는다.

기존 일반 볼륨에서는 모의 서비스가 요청을 받기 전에 예제 등록 여부를 판정한다(#455). 기본 지점 두 곳(p1 서울, p2 부산, 모두 Asia/Seoul)만 있고 다른 테이블이 비었을 때 서울 3건과 부산 2건을 같은 SQL로 한 번 등록한다. 단, scheduled_property_check에 check_id가 `periodic-` 뒤에 숫자만 붙은 형태이고 status가 `succeeded`인 정기 검사 기록은 있어도 되며 그대로 보존한다. 이외의 데이터가 있으면 기본 5건을 다시 등록하지 않는다. 온전한 예제의 추가 예약은 SC-58을 따른다. 동시 기동 시에도 판정과 등록을 직렬화하고 실패 시 예제 전체를 롤백한다.

당일 목록이 비면 CLI 진단으로 예제 상태를 확인한다. 당일 예제가 있으면 화면에서 지점과 필터를 확인하고 필터를 해제한다. 예제가 일부만 남았거나 날짜가 지났거나 승인 전부터 다시 실습하려면 기존 볼륨을 보존하고 별도 프로젝트 이름으로 기동한다.

SC-01·11은 서로 다른 기동 날짜에 새 볼륨으로 각각 실행하고 지점별 U01~U04 응답과 화면의 요약·목록·상세를 DB와 대조한다. 같은 볼륨에서 운영자가 변경한 값과 예약 수가 재기동 후 유지되는지 확인한다. 기본 실행의 조회는 저장된 결과를 사용하며 기존 API와 이벤트 계약을 유지한다.

시뮬레이션은 같은 E2E_CLOCK과 공통 시작 기준시각에서 흐른 경과 시간을 더해 현재 시각을 계산한다. 각 프로세스의 기동 시간을 따로 기준으로 삼지 않는다. 모의 원본과 MySQL 세션 시각, 웹훅 재시도 기한, backend 업무 시계와 분 단위 검사 예약은 같은 경과 시간을 사용한다. [기존 실행기](../simulator/runtime.py)의 고정 시각과 개별 발신자 오프셋을 사용하는 로컬 E2E는 유지한다. SC-13은 지점 자정 전후와 다음 분 검사에서 당일 대상만 포함되는지, SC-14는 주기 검사 전에 원본 변경이 반영되는지, SC-39는 최초 202 유실 후 같은 ID의 재전송과 수신 효과 1건을 확인한다.

구성 검사는 `docker compose config --profiles` 결과가 비어 있고 `docker compose config --services`에 seed와 event-generator가 없는지 확인한다. [구성 인수 검사](../tests/compose_simulation.py)로 각 테스트 구성의 서비스와 내부 포트를 확인하고 별도 프로젝트에서 실제 기동과 잘못된 설정의 시작 차단을 확인한다.

### 설정과 상한

다음 값은 테스트용 시뮬레이션의 기본값이다. 미지정일 때만 적용한다. 개수와 초는 십진 정수이고 범위의 양 끝을 포함한다. 빈 값, 범위 초과, 잘못된 조합은 거부한다.

| 변수 | 기본값 | 유효 조건 |
|---|---|---|
| SIM_SEED | stayready | 영문자·숫자·점·밑줄·붙임표로 된 1~64자 |
| SIM_PROPERTY_COUNT | 3 | 지점 1~10개. p1부터 순서대로 SIM_PROPERTIES를 구성한다. |
| SIM_ROOM_COUNT | 100 | 지점당 2~500실. 1203호와 1205호를 포함한다. |
| SIM_RESERVATION_COUNT | 80 | 지점당 당일 1~499건. 객실 수보다 작고 1205호를 비워 둔다. |
| EVENT_INTERVAL_MIN_SECONDS / EVENT_INTERVAL_MAX_SECONDS | 3 / 15 | 각각 1~3600초, 최소 ≤ 최대 |
| EVENT_MAX_COUNT | 100 | 실행당 생성 요청 1~10000건. demo는 한 건에서 멈춘다. |
| EVENT_MAX_PER_MINUTE | 20 | 1~60건. 전체 지점 합산 직전 60초 이동 창의 생성 요청 상한 |
| EVENT_TYPE_WEIGHTS | 1,1,1,1 | 예약 수정·취소·배정 변경·정비 변경 순서의 정수 가중치 네 개. 각 0~100이며 합은 양수다. |
| WEBHOOK_DUPLICATE_PROBABILITY / WEBHOOK_DELAY_PROBABILITY | 0.05 / 0.10 | chaos에서만 적용한다. 각각 0~1의 유한 십진수로 독립 추첨하며 중복은 추가 1회, 지연은 30초다. |
| CHAOS_FAULTS | none | none 단독 또는 reverse, response-loss, candidate-taken, transient, permanent 중 중복 없는 쉼표 목록. 서로 충돌하는 transient와 permanent는 함께 선택하지 않는다. |

무작위 모드의 계획은 초기 원본 복사본에 계획된 변경과 기록된 외부 입력을 순서대로 적용해 만든다. 실시간 도착·적체는 계획을 다시 추첨하지 않고 실제 실행만 지연시킨다. 유효한 대상이 있는 유형의 가중치만 정규화하고 유형 안에서는 정렬한 대상 중 균등 선택한다. 대상이 없으면 최소 간격 후 다시 확인한다. 분당 상한에 도달하면 창에 여유가 생길 때까지 기다린다. 미전달 웹훅이 100건 이상이거나 전송 실패가 해결되지 않았으면 신규 생성을 보류하고 전달 복구는 계속한다. 대기는 사건 수를 늘리지 않는다. 종료 신호 또는 건수 상한 도달 후 신규 생성은 0건이다. 웹훅 중복·재시도는 별도 HTTP 시도로 센다.

chaos의 reverse는 같은 원본의 앞선 웹훅을 최대 30초 보류해 다음 버전을 먼저 전달한다. response-loss는 안내 성공 커밋 직후 응답을 끊는다. candidate-taken은 승인 직전 다른 예약이 후보를 선점하게 한다. transient와 permanent는 각각 재시도 가능·불가능한 작업 실패를 주입한다. 각 유형은 처음 해당하는 요청에 한 번 적용한다. 대상이 없으면 미주입으로 기록한다. 승인 경합은 409 후 후보 재조회, 응답 유실은 이력 확인 후 중복 발송 0건, 영구 실패는 사유 보존과 재시도 중단을 확인한다.

### 원본과 웹훅

[웹훅 계약](../contracts/stayready/openapi.yaml)의 POST 경로는 `/api/v1/webhooks/{발신자}`다. [발신 구현](../simulator/outbox.py)의 EVENTS와 동일한 조합만 허용한다.

| 발신자 | 사건과 허용 전이 |
|---|---|
| pms · H01 | ReservationChanged는 유효 예약의 수정, ReservationCancelled는 유효 예약의 취소, AssignmentChanged는 숙박 기간 전체에 가용한 객실로 배정 변경을 확정할 때 발생한다. 취소는 되돌리지 않는다. |
| housekeeping · H02 | RoomConditionChanged는 청소·검수·사용 가능 상태 중 실제 변경이 있을 때 발생한다. demo는 1203호의 outOfService를 true로 바꾼다. |
| access · H03 | AccessGrantPrepared는 유효한 최신 배정의 권한 준비 성공, AccessGrantRevoked는 기존 권한의 회수 성공에만 연결한다. |
| messaging · H04 | GuestNoticeDispatched는 해당 안내 요청의 발송 성공에만 연결한다. 고객 열람을 뜻하지 않는다. |

원본과 event_outbox를 함께 커밋한다. 롤백 시 웹훅은 0건이다. SC-39에서는 SC-14의 다섯 원본 변경을 주기 검사 전에 대조한다. 수신함 저장 후 202, 저장 실패 503, 발신자 불일치 403, 같은 키의 본문 충돌 409를 확인한다. 응답 유실과 일시 실패는 같은 발신자·ID·본문으로 재전송한다. SC-40에서는 발신자가 다르면 같은 ID도 독립 사건이다. 중단 후 미처리 구독자만 재개하고 각 구독자의 효과는 한 번이다. 늦은 구버전은 취소와 최신 배정을 덮어쓰지 않으며 버전 없는 사건은 원본을 다시 조회한다.

### 모의 원본 제어 (#333)

[기존 제어기](../simulator/control.py)의 내부 POST /__control을 활성화한 모의 환경에서만 worker 자격으로 JSON을 보낸다. [서버 제어 계약](e2e/openapi.yaml)은 service가 app인 요청에만 적용한다. PMS 제어는 service를 pms로 두고 action과 details를 아래와 같이 구성한다. 공통 필드는 허용 지점 propertyId, 해당 지점의 reservationId(각각 비어 있지 않은 문자열), expectedReservationVersion(0 이상 정수)이다.

| action | 공통 필드 외 details | 원본 변경과 H01 |
|---|---|---|
| change-reservation | checkInAt | 오프셋이 있는 ISO 8601 시각으로 같은 지점 현지 입실일 안에서 입실 시각을 변경한다. ReservationChanged를 발행한다. |
| cancel-reservation | 없음 | confirmed를 cancelled로 변경하고 ReservationCancelled를 발행한다. |
| change-assignment | roomId | 기존과 다른 같은 지점·등급의 가용 객실로 전 숙박 기간을 배정한다. [PMS](../simulator/pms.py)의 기간 중복 검사를 적용한다. 외부 변경은 origin을 import로 두고 AssignmentChanged에 operationKey를 넣지 않는다. 운영자 승인이나 작업 성공을 만들지 않는다. |

예약 행을 잠그고 confirmed와 기대 버전 일치를 확인한다. 배정은 관련 객실을 정렬해 잠그고 숙박 기간 전체를 재검증한다. 예약 버전은 매 변경에 1 증가하고 배정 버전은 배정 변경에만 1 증가한다. 성공은 200과 eventId·sourceVersion을 반환한다. sourceId는 예약 ID, sourceVersion은 새 예약 버전이다. 잘못된 입력·대상 없음·취소 후 변경·구버전·무변경은 400 invalid-parameter이며 추가 효과는 없다. 같은 버전으로 경합하면 한 건만 성공한다. 제어 요청 재실행과 달리 웹훅 재전송은 기존 Outbox의 ID와 본문을 유지한다.

[시드](../simulator/seed.md)의 p1/A를 각 사례마다 새로 준비한다. 초기 예약·배정 버전 12·7에서 16:30 수정, 취소, 1205호 배정을 각각 실행하면 13·7, 13·7, 13·8이다. 정비는 기존 housekeeping의 set-room-condition에 propertyId·roomId 및 cleaned·inspected·outOfService 불리언을 전달한다. 원본과 Outbox를 같은 트랜잭션에 쓰고 enqueue 직후 예외를 주입해 양쪽 변경과 웹훅이 모두 0건인지 확인한다. 커밋 시 [웹훅 검사](../tests/e2e/test_webhooks.py)와 같이 원본 재조회와 발신자별 수신·구독자 효과를 대조한다(SC-39·40).

출입·안내 성공은 실제 모의 작업에만 연결한다. SC-06에서는 취소 후 이전 버전 웹훅을 보내고 예정 시각까지 진행해 신규 배정·발급·안내 0건을 확인한다. SC-46에서는 취소 전에 시작한 검사가 늦게 끝나도 excluded를 유지한다. 별도 정상 예약에서 권한 성공 웹훅 뒤 늦은 pending이나 응답 유실이 와도 succeeded를 유지하고 안내는 한 번만 예약한다.

### 시계와 재현 판정

[기존 E2E 시작 시각](../tests/e2e/conftest.py)인 `2026-12-16T15:30:00+09:00`을 E2E_CLOCK 기본값으로 삼는다. 오프셋이 있는 ISO 8601 시각을 받아 UTC로 비교하고 지점 현지 시각으로 당일을 판정한다. 생성기, 모의 원본, Outbox 전달·재시도, 서버 업무 시계를 같은 가상 경과 시간으로 진행한다. 발신자 하나의 advance-clock만으로 전체 실행을 진행하지 않는다. 실제 HTTP 제한 시간과 테스트 종료 기한은 별도의 단조 시계로 측정한다.

재현 입력은 초기 데이터·생성기 버전, 시드, 모드와 유효 설정 전체, 시작 시각과 시계 진행 기록, 운영자 승인·장애 제어 등 외부 입력의 가상 시각과 순번이다. 같은 시각은 기록한 순번으로 정렬한다. 생성과 장애 추첨은 독립 난수열을 사용한다. 동일 입력으로 새 격리 환경에서 두 번 실행해 계획 순번·예정 시각·유형·대상·기준 버전을 먼저 비교한다. 네트워크 도착 순서를 계획 순서로 사용하지 않는다. 실행 시 이미 무효인 대상은 강제 변경하지 않고 건너뛴 사유를 기록한다.

실행 ID와 사건 순번으로 발신자·이벤트 ID·원본 버전, 실제 도착 시각·순서, HTTP 결과, 구독자 처리와 업무 효과를 연결한다. 생성 요청 수, 원본 커밋 수, HTTP 시도 수, 실제 신규 안내 수는 구분한다. 인증값과 요청 원문은 기록하지 않는다. [기존 웹훅 검사](../tests/e2e/test_webhooks.py)는 원본 롤백·중복·구독자 복구·확인 순서를 검증한다. 테스트 모드 오설정 거부, 전송량 제한, 시계 동기화와 두 실행의 계획 비교는 #329 이후 별도 검증 대상이다.

### 무작위 사건 생성기의 내부 제어 (#334)

random 생성기는 worker 자격으로 모의 PMS의 POST /__control에 service=pms, action=generator-state, details={}를 보낸다. 모의 서비스는 허용 지점의 예약 상태·기간·등급·배정·버전, 객실 등급·기간별 점유·정비 상태와 버전, 전체 미전달 건수와 그중 전달 시도가 있었던 건수를 한 읽기 트랜잭션에서 반환한다. 생성기는 DB에 직접 접근하지 않는다. 상태 조회 실패, 미전달 100건 이상 또는 미전달 중 시도 이력이 있는 건이 하나라도 있으면 다음 변경을 보류한다.

초기 상태에서 위 가중치 표의 순서를 고정하고 지점·예약·객실 ID 순으로 후보를 정렬한다. 예정 시각은 E2E_CLOCK에 추첨한 간격을 누적한다. [계획 검사](../tests/compose_simulation.py)의 JSON 한 줄에 kind=plan, 1부터 증가하는 sequence, scheduledAt, eventType, target, 변경 전 sourceVersion을 한 번씩 남긴다. 적체가 풀려도 계획을 재추첨하지 않는다. 실제 요청 직전에 종료 신호와 전송량 상한을 재확인하고 응답이 유실돼도 요청 횟수에 포함한다.

변경은 위 네 모의 제어만 사용한다. 생성기는 set-room-condition에 expectedSourceVersion을 추가한다. 해당 필드가 있으면 정비 서비스는 같은 쓰기 트랜잭션에서 기대 버전과 실제 상태 변경을 확인하고 불일치·무변경은 400 invalid-parameter로 거절한다. 기존 제어 호출은 이 필드를 생략할 수 있다. p1/A의 1203호 고장 후 승인 전 자동 배정·안내가 없는지(SC-02), 취소 후 구버전 변경과 중복 발행이 없는지(SC-06·39), 가용 후보가 없는 배정 변경만 허용하면 대기하는지(SC-08) 확인한다.

## 외부 이벤트 알림 (SC-58 · AC-58)

- 일반 Compose에서만 온전한 기본 5건과 추가 키의 충돌 여부를 확인한 후 서울 17건, 부산 18건을 한 번 보충한다. 모의 서비스는 추가 객실만 대상으로 10초마다 지점을 번갈아 정비 상태와 원본 버전을 갱신하고 같은 트랜잭션에서 RoomConditionChanged를 발신 대기열에 넣는다. 기존 웹훅 인증과 재전송 규칙을 사용한다. 격리된 시뮬레이션의 가상 시각과 시드는 유지한다.
- U12는 운영자 인증과 지점 권한 확인 후 읽기 전용 조회로 event_inbox의 해당 지점 pms·housekeeping·access·messaging 수신 기록만 반환한다. 수신 시각 내림차순, 발신자와 이벤트 ID 오름차순이다. 같은 발신자와 이벤트 ID의 재수신은 기존 기본 키로 중복을 차단한다. 수신 시각은 서버 시계 기준이며 업무 적용 성공을 의미하지 않는다. 대상과 정비 상태는 data에 있는 계약 필드만 노출하고 없으면 null로 반환한다. 원문과 내부 이벤트는 반환하지 않는다.
- frontend의 shared/api는 생성된 U12 타입으로 응답을 검증한다. app의 입실 목록은 센터가 닫혀 있어도 화면이 보이고 온라인이면 5초 주기로 읽는다. 브라우저에서 지점별로 발신자와 이벤트 ID 쌍을 구분해 읽음을 보존한다. 새 항목과 미확인 수를 갱신하며 예약 상태를 변경하지 않는다.
- TC-58은 두 지점 원본과 웹훅 수신, U12 및 화면을 대조한다. 재전송·동시각 정렬·지점 격리·읽음 유지·오류 복구·키보드 조작을 확인한다. 기존 예제 승인과 재기동 후 예약 수 유지도 검사한다.
