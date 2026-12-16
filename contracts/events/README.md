# 이벤트 v1 검증

[Wiki Domain-Events](https://github.com/kyhsa93/stay-ready/wiki/Domain-Events) 9a5eafb와 [설계](../../docs/design.md)의 가상 사례를 사용한다. 저장소 루트에서 Node.js 22로 실행한다.

```sh
(
  set -e
  deps=$(mktemp -d)
  trap 'rm -rf "$deps"' EXIT
  npm install --prefix "$deps" --ignore-scripts --no-audit --no-fund ajv@8.20.0 ajv-formats@2.1.1 yaml@2.8.2
  NODE_PATH="$deps/node_modules" node contracts/events/verify.cjs
)
```

두 스키마는 JSON Schema 2020-12를 쓴다. domain.schema.yaml은 루트 내부의 여덟 전이를 정의한다. integration.schema.yaml은 입실 준비가 객실 변경에 전달하는 두 사건을 정의하고 외부 일곱 사건의 구조는 [웹훅 명세](../stayready/openapi.yaml)를 참조한다. 검증기는 두 파일을 로컬에서 읽고 참조 주소를 등록하므로 외부 시스템을 호출하지 않는다. accepted.yaml의 사례는 각각 독립된 입력이다. rejected.yaml의 각 행은 해당 유형의 첫 정상 예시에 봉투 변경(patch) 또는 본문 변경(data)을 적용한다.

- 준비 건의 sourceId는 예약 ID, 변경 건의 sourceId는 변경 ID다. 내부 사실의 sourceVersion은 해당 원본 버전이며 최종 검사에서는 검사 세대를 사용한다. 외부 사실은 PMS의 예약, 정비의 객실, 출입의 권한, 안내의 발송 ID를 사용한다. 발신자, 지점, 원본 종류와 ID가 다른 버전은 비교하지 않는다.
- AssignmentProblemDetected를 AssignmentProblemIdentified로 변환할 때 같은 문제 ID를 유지한다. ReadinessCheckCompleted는 최신 검사만 발행한다. 구독자는 예약·배정 버전·발송 기록을 확인하고 이미 반영한 세대 이하를 무시한다. 취소는 종결 상태다. 동일 배정에서 검사 대체 시 후속 검사가 연결 정보를 이어받는다.
- TC-39~41에서 웹훅 자격 없음은 401, 인증 후 경로·발신자·지점 권한 위반은 403이다. 허용되지 않은 유형, 중복 JSON 키, sourceId 또는 지점 불일치, 형식 오류는 400이다. 명령 결과에는 operationKey가 필요하다. sourceVersion이 null이면 data.observedAt이 필수이며 최신 원본을 재조회한다. 시각만으로 버전 순서를 결정하지 않는다.
- TC-33에서 발행자 상태와 outbox는 함께 커밋한다. 롤백하면 발행은 0건이다. 커밋 뒤 중단되면 같은 ID로 재개한다. 수신함 저장 후 202를 반환한다. ACK 유실 시 같은 발신자와 ID, 같은 JSON 값이면 202를 재생하고 다른 내용이면 409로 거부한다. 429는 Retry-After를 우선하며 시간 초과와 5xx는 같은 사건을 재전송한다.
- TC-40에서 (subscriber, producer, eventId)를 구독자 효과와 함께 커밋한다. 검증기는 같은 ID의 정비·PMS 사건과 중단된 room-change 구독자의 재개를 메모리에서 대조한다. 같은 사건을 두 번 소비해도 구독자별 기록은 각 하나다. 중복 키 검출, 인증, 원본 재조회, 실제 커밋·롤백과 후속 효과는 [웹훅 통합 테스트](../../tests/e2e/test_webhooks.py)에서 검증한다.
