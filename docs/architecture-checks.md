# Kotlin 백엔드의 DDD 및 계층 검사

백엔드, StayReady OpenAPI 계약, E2E 또는 아키텍처 검사 도구가 바뀐 PR과 main 푸시에서 **Kotlin Harness and ArchUnit**을 실행한다. 로컬에서는 JDK 21, Bash, curl, unzip, shasum을 준비하고 저장소 루트에서 다음 명령을 실행한다.

```sh
bash tools/architecture/check.sh
```

검사 도구는 임시 디렉터리에 받아 SHA-256을 확인한다. 먼저 정상·위반 Kotlin 예제를 컴파일해 검사기 자체를 검증한다. Gradle Wrapper로 backend의 `clean classes`를 실행한다. 운영 도메인과 JPA 엔티티가 필요하다. 진입점 두 클래스를 제외한 미분류 클래스와 소스 경로·패키지 불일치는 실패한다.

## 공통 모듈 경계

[설계의 소유권 표](design.md#경계와-소유권)에 지정한 여덟 기능은 `stayready.shared.<기능>` 패키지 아래 필요한 `application`, `infrastructure`, `interfaces` 계층만 사용한다. 공통 모듈은 다른 모듈의 application 계약만 사용할 수 있다. 예를 들어 integration은 http의 ServiceClient에, persistence는 transaction의 Transactions에 의존한다. 업무 컨텍스트도 공통 기능을 application을 통해서만 사용한다. 공통 기능별로 계층과 순환 의존을 검사한다.

- `legacy-platform`은 이전 platform 패키지의 재도입을 차단한다.
- `shared-package`는 등록되지 않은 기능, domain 계층, 임의의 하위 패키지를 차단한다.
- `shared-to-business`는 공통 모듈에서 업무 코드나 서버 진입점으로 향하는 의존을 차단한다.
- `shared-technical-dependency`는 cqrs, transaction, persistence, clock, security, http에서 입실과 외부 원본 연동을 담당하는 arrival, integration으로 향하는 의존을 차단한다.
- `arrival-lock-owner`는 기술 모듈에 `withArrivalLock` 메서드를 다시 선언하면 실패한다. 이름이 다른 메서드나 SQL의 업무 의미는 리뷰에서 확인한다.
- `shared-internal`은 모듈 경계 밖에서 공통 기능의 구현이나 HTTP 어댑터를 직접 사용하는 경우다.

## 2단계 설계와 3A 구현

초기 구성은 backend/ 단일 Gradle 모듈이다. backend/src/main/kotlin 아래 디렉터리와 패키지를 일치시킨다. 예를 들어 `stayready.rooms.domain.Room`에서 `stayready.rooms`가 컨텍스트다. 계층 이름은 아래 네 가지를 사용한다.

| 계층 | 책임 | 직접 의존을 금지하는 대상 |
|---|---|---|
| domain | Aggregate와 불변식, 도메인 정책 | application, infrastructure, interfaces, Spring, JPA, Hibernate |
| application | 유스케이스 조율과 포트 | infrastructure, interfaces |
| interfaces | 요청 변환과 응답 매핑 | infrastructure |
| infrastructure | 저장소 구현과 외부 연동 | interfaces |

ArchUnit은 컴파일된 운영 클래스의 의존성을 읽는다. 다른 컨텍스트의 domain 및 infrastructure 직접 접근과 컨텍스트 간 순환을 금지한다. 공개 application 계약이나 통합 이벤트를 사용한다. JDBC와 JPA 의존은 infrastructure에 두고 JPA 엔티티는 그 아래 persistence에 둔다. 도메인은 Repository 인터페이스를 정의한다. 구현이 엔티티를 매핑하며 Aggregate의 상태 변경은 도메인 메서드로 수행한다. JDBC 잠금과 JPA 변경을 함께 사용하는 경로는 같은 데이터소스와 트랜잭션으로 묶고 MySQL 롤백 테스트를 유지한다. 모듈을 분리하면 검사 대상 소스와 클래스 경로도 함께 확장한다.

## 소스 검사

[플레이북 Kotlin Harness](https://github.com/kyhsa93/backend-service-playbook/tree/08f93ab971d883608176016f3d692d068d460bb5/implementations/kotlin-springboot/harness/src)의 공통 코드와 규칙 36개를 [MIT 라이선스](../tools/architecture/harness/LICENSE)와 함께 포함했다. 각 규칙의 PASS, FAIL, SKIP은 발견 항목 수다. 대상이 없는 SKIP은 검증 통과를 뜻하지 않는다. FAIL은 한 건이라도 빌드를 중단한다.

StayReady에 맞춰 아래 항목을 조정했다.

- 예제 패키지를 stayready로 변경했다. 업무 도메인에는 application/command와 application/query에 실제 Kotlin 파일이 필요하다. 공통 기능은 별도의 패키지 규칙을 적용한다. HTTP를 노출하지 않는 내부 컨텍스트도 있어 interfaces는 사용 시 위치와 의존성을 검사한다.
- 이벤트 리스너는 application/event에 둔다. delivery의 JdbcEventStore에서 발행·중계·소비 구현을 검사한다. 안내 발송 경합 테스트는 tests/e2e/test_handoff.py에서 확인한다. 테스트 실행과 트랜잭션 원자성 검증은 별도로 수행한다.
- API는 contracts/stayready/openapi.yaml의 메서드와 경로, 요약, 설명, 오류 응답을 확인한다. 오류 응답은 계약의 필수 code·message와 선택 changeId를 기준으로 검사한다. 웹훅은 발신자 네 경로를 각각 대조한다. 이 검사는 저장소의 YAML 들여쓰기와 컨트롤러의 리터럴 경로를 전제로 한다.
- 도메인에서 생성하는 UUID와 타입 추론을 쓴 가변 속성도 검사한다. 스키마 자동 변경 설정은 YAML, properties와 Kotlin 설정에서 확인한다. 환경 변수로 주입한 설정이나 런타임 동작은 정적 검사 범위 밖이다.
- 검사기 회귀 예제는 계층 역전, 미분류 클래스, 컨텍스트 간 직접 참조·순환, CQRS 누락과 스키마 자동 변경을 포함한다.

## Aggregate 동작별 명령

상태를 변경하는 각 공개 동작과 생성 팩토리는 고유한 `XCommand` 데이터 클래스와 같은 컨텍스트의 `XCommandHandler.execute(command: XCommand)`에 대응한다. 예를 들어 `RoomChange.approve`의 입력은 `ApproveRoomCommand`다. 외부 작업 원장에 저장하는 메시지는 이 명령을 대신하지 않는다. 이벤트 처리기는 해당 명령을 만들어 CommandBus에 전달한다. 도메인이 application 타입을 참조하지 않도록 핸들러가 명령에서 필요한 값과 검증 근거를 추출한다.

Kotlin 구문 트리에서 domain의 private 주 생성자 클래스와 그 companion의 공개 함수를 찾는다. 읽기 전용 값은 프로퍼티로 표현하고 저장소 복원은 internal로 제한한다. ArchUnit은 실제 호출 클래스와 공개 execute의 인자 타입을 검사한다. 동작 누락, 명령 공유, 공개 메서드의 직접 우회 호출, 이름이 같은 동작의 오버로드는 실패한다. 명령의 내용이 의도에 맞는지, 비공개 보조 메서드의 실행 경로와 트랜잭션이 적절한지는 리뷰한다.

## 명령 처리와 저장 경로

기존 객체를 변경하는 명령 처리기는 같은 컨텍스트의 도메인 Repository로 객체를 불러오고, 객체의 동작을 실행한 뒤, 변경된 객체를 같은 Repository의 `save<Noun>`에 전달한다. 새 객체는 도메인 팩토리로 생성해 저장한다. 이미 처리한 요청이나 상태가 바뀌지 않은 경우에는 저장을 생략할 수 있다.

| 컨텍스트 | Aggregate | 책임 |
|---|---|---|
| change | RoomChange | 제안, 승인, 변경 단계와 이력 발생 |
| dispatch | Operation | 예약, 인계, 결과, 재시도, 취소 |
| readiness | ReadinessCase | 검사 세대, 판정, 관측, 취소와 문제의 개설·해소 |
| readiness | Batch, BatchArrival | 일괄 검사와 대상 예약 등록 |
| delivery | WebhookReceipt | 최초 접수와 재전송·충돌 판단 |
| reporting | EvaluationRun | 평가 입력과 실행 결과 |

권한 회수 대상 조율, 외부 명령 실행과 결과 전달, 원본 조회가 필요한 준비 검사처럼 다른 명령을 호출하는 처리기는 실제 쓰기를 전용 명령 처리기에 위임한다. 예를 들어 `ExecuteCheckCommandHandler`는 원본 근거를 수집해 CommandBus로 FinishCheckCommand를 보내고 `FinishCheckCommandHandler`가 잠금 조회, `ReadinessCase.finish`, 저장을 담당한다.

예약 이력은 여러 컨텍스트의 사실을 모은 조회 모델이다. `RoomChange`가 보유한 변경 사실은 저장 시 `RoomChangeSavedEvent`로 발행한다. reporting의 이벤트 처리기는 작업 전이와 검사 결론을 포함해 같은 트랜잭션에서 조회 모델에 반영한다. 조회 모델 기록이 실패하면 업무 변경도 롤백한다.

### 동기식 메시지 전달

`shared.cqrs.application`에 정의한 세 인터페이스를 주입한다. Spring 등록과 타입별 처리기 탐색은 `shared.cqrs.infrastructure`가 담당한다.

| 호출 | 입력 | 처리기 | 결과 |
| --- | --- | --- | --- |
| `commandBus.execute(command)` | `Command<R>` | `CommandHandler<C, R>` 하나 | R |
| `queryBus.execute(query)` | `Query<R>` | `QueryHandler<Q, R>` 하나 | R |
| `eventBus.publish(event)` | `Event` | `EventHandler<E>` 0개 이상 | Unit |

Spring 빈 초기화 시 활성 처리기를 실제 메시지 클래스별로 등록한다. 같은 명령이나 조회에 처리기가 중복되면 등록에 실패한다. 비활성 프로필 등으로 등록되지 않은 명령이나 조회를 실행하면 호출 시 실패한다. 이벤트는 구독자가 없으면 종료하고 여러 명이면 Spring의 `@Order` 순서로 호출한다. 처리기는 호출 스레드의 트랜잭션에 참여한다. 예외가 발생하면 다음 구독자를 호출하지 않고 호출자에게 전파한다. 외부 전송의 영속화와 재시도는 기존 아웃박스가 담당한다.

### CI가 검사하는 범위

`HandlerRules.kt`와 `BusRules.kt`는 메시지와 처리기의 제네릭 계약, 명령·조회별 처리기의 유일성, 구체 처리기 직접 참조를 검사한다. 버스 구현 밖에서 처리기 인터페이스를 주입하거나 직접 호출할 수 없다. 명령에서 QueryBus, 조회에서 CommandBus, 도메인에서 모든 버스 의존을 금지한다. Spring 이벤트 발행자와 리스너를 통한 우회도 검사한다.

CommandBus에 전달하는 명령의 구체 타입을 바이트코드에서 추적한다. 타입을 확인할 수 없는 위임과 명령 간 순환은 실패한다. 별도 협력 객체나 이벤트를 거치는 경로까지 정적으로 추적하지는 않는다. 실행 중에는 같은 스레드의 호출이 끝나기 전에 같은 메시지 타입이 다시 들어오면 순환으로 거부한다. 다른 스레드로 넘어가는 경로는 이 검사의 범위 밖이다.

`RepositoryFlow.kt`는 컴파일된 `execute`에서 같은 클래스의 보조 메서드와 JVM 람다 호출을 따라간다. 다음 위반을 발견하면 `bash tools/architecture/check.sh`가 실패한다.

- `command-domain`은 도메인 동작을 호출하지 않고 해당 동작에 도달하는 다른 명령에도 위임하지 않는 경우다. 위임끼리의 순환만으로는 통과할 수 없다.
- `command-load`는 기존 객체의 동작에 앞서 해당 타입 또는 그 컬렉션을 반환하는 저장소 호출이 없는 경우다. 생성 팩토리는 사전 조회가 필수가 아니다.
- `command-save`와 `command-write-order`는 동작 뒤에 해당 타입을 인자로 받는 저장 호출이 없거나 동작보다 먼저 저장하는 경우다.
- `repository-write`는 같은 컨텍스트의 명령 처리기 밖에서 저장소의 save 메서드를 호출하는 경우다.
- `direct-write`와 `direct-sql`은 도메인 저장소 구현체 밖의 JDBC·JPA 쓰기 호출과 인프라의 변경 SQL 상수를 검사한다. 기술적 전달 기록은 JdbcEventStore의 event_outbox·subscriber_receipt·subscriber_retry, 조회 모델은 JdbcReservationHistory의 reservation_history로 한정한다.

정적 검사는 바이트코드에 나타난 타입과 호출 순서를 비교한다. 모든 조건 분기에서 조회한 인스턴스가 그대로 저장되는지, 동적 SQL과 리플렉션이 규칙을 지키는지, 업무 판단이 도메인에 있는지는 리뷰로 확인한다. 잠금, 중복 처리, 롤백은 MySQL 회귀 검사와 HTTP 인수 테스트로 검증한다.

## CQRS 참조 방향

`application/command`와 `application/query`는 서로의 서비스, 포트, 값 타입, 확장 함수를 직접 참조할 수 없다. `domain`과 `application/query` 사이의 직접 참조도 양방향으로 금지한다. 같은 컨텍스트와 다른 컨텍스트 및 각각의 하위 패키지에 적용한다.

| 출발 패키지 | 직접 참조할 수 없는 패키지 |
|---|---|
| application/command | application/query |
| application/query | application/command, domain |
| domain | application 전체, infrastructure, interfaces |

Kotlin 구문 트리로 별칭과 와일드카드를 포함한 import를 확인하고 ArchUnit으로 컴파일된 타입 의존성을 검사한다. 타입 별칭처럼 바이트코드에 남지 않는 전체 경로 참조도 Kotlin 구문 트리에서 검사한다. 기존 조회의 쓰기 저장소 참조 금지 규칙도 유지한다.

명령 핸들러가 Aggregate를 불러올 때는 같은 컨텍스트의 도메인 Repository 조회 메서드를 사용한다. 예약 목록과 변경 ID 단건, 문제 ID 조회에 필요한 지점·예약·식별자를 직접 전달한다. 도메인에는 Query 객체를 두지 않는다. 검사기는 domain 하위에서 이름이 Query로 끝나는 클래스, 인터페이스, object, 중첩 타입과 타입 별칭 및 query 하위 패키지의 타입을 거부한다. 독립 읽기 요청은 application/query의 QueryHandler와 ReadPort가 처리한다.

명령 실행에 필요한 잠금과 원본 확인은 명령 측 포트로 표현한다. 공용 규칙은 도메인에 두고 외부 원본은 어댑터 계약을 통해 사용한다. 중간 객체를 만들어 금지된 호출을 우회하는지, 실행 시 동적으로 연결되는 의존이 있는지는 리뷰에서 확인한다.

## Kotlin 역할별 이름과 진입점

[플레이북의 Handler 기반 CQRS](https://github.com/kyhsa93/backend-service-playbook/blob/08f93ab971d883608176016f3d692d068d460bb5/docs/architecture/cqrs-pattern.md)를 적용한다. 파일명은 [Kotlin 명명 규칙](https://github.com/kyhsa93/backend-service-playbook/blob/08f93ab971d883608176016f3d692d068d460bb5/implementations/kotlin-springboot/docs/conventions.md)처럼 최상위 타입 이름과 일치시킨다. 각 핸들러는 담당 객체 하나를 인자로 받는 공개 함수 하나를 제공한다. Kotlin의 기본 public 가시성도 허용한다.

| 패키지 | 처리 객체 | 공개 진입점 |
|---|---|---|
| application/command | `ApproveRoomCommandHandler` | `execute(command: ApproveRoomCommand)` |
| application/query | `GetRoomQueryHandler` | `execute(query: GetRoomQuery)` |
| application/event | `RecordCancellationEventHandler` | `handle(event: ReservationCancelledEvent)` |

명령과 조회는 같은 패키지에서 입력 타입 이름에 Handler를 붙인다. 이벤트는 처리 목적에 따라 여러 구독자가 같은 사건을 받을 수 있다. 이벤트 처리기 이름은 EventHandler로 끝내며 진입점은 handle이다. 취소 이벤트처럼 실행 순서가 중요한 구독은 순서와 트랜잭션을 유지한다.

명령·조회·이벤트 입력은 불변 데이터로 전달한다. 조회 요청과 데이터 접근 포트를 구분해 읽기 포트에는 ReadPort를 붙인다. 유스케이스 결과는 Result, 외부 어댑터 포트는 Adapter로 끝낸다. 컨트롤러는 요청 객체를 구성해 해당 버스에 전달한다. 중계, 실행 주기, 잠금과 같은 기술 지원 기능은 처리 진입점과 분리한다.

플레이북의 36개 규칙에 더해 Kotlin 구문 트리에서 파일과 타입 이름, 공개 함수의 이름과 인자 수, 변경 가능한 입력과 수신 대상 누락을 확인한다. ArchUnit은 실제 컴파일된 메서드의 인자 타입을 확인한다. 호출 의도와 이벤트 시제, 런타임 연결, 입력 객체가 담은 컬렉션의 불변성은 리뷰와 회귀 테스트에서 확인한다.

## 독립 PR 리뷰

sr_reviewer는 변경된 시나리오를 기준으로 다음 질문을 검토하고 파일 위치와 판단 근거를 남긴다.

- 한 트랜잭션에서 반드시 지켜야 하는 불변식과 Aggregate 경계가 일치하는가? 다른 Aggregate를 객체 그래프로 묶지 않고 식별자로 참조하는가?
- 객실 변경 승인 시 중복 배정 방지 같은 정책을 도메인이 소유하는가? 컨트롤러나 저장소에 판단이 흩어지지 않았는가?
- 컨텍스트 사이에 내부 모델이 노출되는가? 공통 패키지를 통해 의존성 제한을 우회하지 않는가?
- 예약 변경과 외부 알림 사이의 실패, 중복 이벤트, 재시도 시 일관성을 테스트로 입증하는가?
- CI가 실제 운영 클래스를 검사했는가? 검사에서 제외된 패키지와 동적 의존성에 위험이 남았는가?

### 저장소와 도메인 타입 사용 관계

검사기는 비공개 주 생성자와 공개 도메인 동작이 있는 Aggregate에 같은 패키지의 `<Aggregate>Repository`를 요구한다. 저장소는 `save`로 시작하는 메서드를 하나 이상 제공하고 상속받은 저장 메서드도 해당 루트 하나만 인자로 받는다. 내부 객체나 부분 상태만 따로 저장하면 `repository-root`가 발생한다. 저장소 누락은 `repository-missing`, 저장 메서드 누락은 `repository-save-missing`으로 구분한다.

운영 바이트코드에서 최상위 도메인 타입을 참조하는 다른 타입이 없으면 `domain-unused`, 인프라에서만 참조하면 `domain-infrastructure-only` 경고를 표시한다. 중첩 클래스와 동반 객체의 참조는 바깥 타입에 합산한다. 같은 파일의 다른 최상위 타입도 사용자로 인정한다. 테스트, 리플렉션, 직렬화 또는 컴파일 시 제거된 참조는 집계되지 않을 수 있다. 경고만으로 빌드를 중단하지 않는다. 리뷰에서는 Aggregate 내부에서 사용하는 값인지, 조회 모델이나 기술 구현에만 필요한 값인지 확인한다.

### 조회 어댑터의 판정 책임

`application.query`의 `*ReadPort`를 구현한 클래스는 저장된 값을 읽어 조회 모델로 매핑한다. `JdbcDailyArrivals`는 확정된 준비 상태와 관측을 `StoredDailyArrival`에 담는다. 목록과 요약 처리기는 같은 조회 시각을 사용해 각 행의 상태를 계산한다. 상세 처리기는 스냅샷에서 읽은 시각을 사용한다. `CurrentAssessment`와 `StoredObservation`은 조회 모델에 속한다. 응답 우선순위와 권장 조치는 도메인 타입을 받지 않는 `application.support.ResponsePolicy`를 공유한다. 만료 기준은 `ReadinessExpiryTests`에서 119초, 120초, 121초의 검사 결과와 조회 결과를 대조한다.

`read-port-domain-call`은 포트 구현체와 그 중첩 클래스에서 도메인 메서드를 직접 호출하거나 메서드 참조로 연결하면 실패한다. 상속한 포트와 동반 객체에 대한 호출도 검사한다. 조회 DTO 생성과 필드 매핑은 허용한다. 도메인의 프로퍼티 접근이 JVM의 getter 호출로 컴파일될 때도 검사 대상이다. 별도 협력 객체 내부의 간접 호출과 리플렉션은 리뷰에서 확인한다.
