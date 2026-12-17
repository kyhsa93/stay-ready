# 객실 변경을 안전하게 처리하기 위한 설계 선택

고객에게 1207호를 안내한 뒤 고장이 확인됐다고 가정한다. 운영자가 1209호를 선택해도 새 배정과 기존 권한 회수가 확인되기 전에는 새 출입 권한을 준비하지 않는다. 이 순서를 지키기 위해 다음과 같이 구현했다.

## 1. 변경 통지와 주기 조회를 함께 사용한다

웹훅으로 변경을 빠르게 반영하고 매분 당일 예약을 다시 확인한다. 웹훅에만 의존하면 조회량은 줄지만 통지가 유실될 때 오래된 판정이 남는다. 마지막 관측이 120초 이상 지나면 조회 시점에도 해당 조건을 미확인으로 바꾼다. 원본 장애가 길어지면 준비 완료로 표시되는 예약이 줄어들 수 있다.

[검사 예약](../backend/src/main/kotlin/stayready/readiness/infrastructure/BatchScheduler.kt) · [시점별 판정](../backend/src/main/kotlin/stayready/readiness/application/query/CurrentAssessment.kt) · [관측 갱신 검사](../tests/example_freshness.py)

## 2. 사건을 MySQL에 기록하고 전달한다

동기 HTTP 호출만으로 연결하면 데이터 변경 직후 전송에 실패한 사건을 복구하기 어렵다. 모의 발신 서비스는 원본 변경과 함께 Outbox에 기록한다. 수신 측은 발신자와 사건 ID로 재전송을 식별하고 구독자별 처리 상태를 관리한다. 이 방식은 폴링과 보관 비용이 들며 적체와 반복 실패를 감시해야 한다.

[수신 처리](../backend/src/main/kotlin/stayready/delivery/infrastructure/persistence/WebhookReceiptRepositoryImpl.kt) · [웹훅 회귀 검사](../tests/e2e/test_webhooks.py)

## 3. 추천과 최종 배정을 구분한다

추천과 동시에 객실을 선점하면 승인 대기 중 다른 예약이 그 객실을 쓸 수 없다. 승인할 때 예약 버전과 가용성을 다시 확인하고 PMS가 최종 배정을 확정한다. 확인 직후에도 다른 예약이 선점할 수 있다. 충돌하면 기존 제안을 무효화하고 후보를 다시 조회한다.

[승인 규칙](../backend/src/main/kotlin/stayready/change/domain/Approval.kt) · [가상 PMS](../simulator/pms.py) · [경합 복구 검사](../tests/e2e/test_change_recovery.py)

## 4. 응답이 유실되면 먼저 처리 결과를 조회한다

발송 서버가 요청을 저장한 뒤 연결이 끊기면 호출자는 성공 여부를 알 수 없다. 즉시 새 명령을 보내면 고객에게 같은 안내가 두 번 갈 수 있다. 기존 작업 키로 결과를 확인한 뒤 재시도 여부를 정한다. 공급자가 키와 결과 조회를 지원해야 하고, 확인이 안 되는 동안에는 다음 단계가 지연된다.

[복구 정책](../backend/src/main/kotlin/stayready/dispatch/domain/RecoveryPolicy.kt) · [권한과 안내 인계 검사](../tests/e2e/test_handoff.py)

## 5. 시크릿은 서버 기동 시 한 번 읽는다

주기 조회는 교체된 설정을 빠르게 반영하지만 정상 운영 중에도 외부 호출이 발생한다. 서버는 시작할 때 설정을 검증하고 누락되면 기동을 중단한다. 설정 변경은 재기동으로 반영한다. Compose의 시크릿 등록 작업과 서버의 조회를 구분해 검사한다.

[기동 초기화](../backend/src/main/kotlin/stayready/shared/security/infrastructure/SecretInitializer.kt) · [조회 횟수와 복구 검사](../tests/secret_startup.py) · [LocalStack 복구](https://github.com/kyhsa93/stay-ready/wiki/Operations)
