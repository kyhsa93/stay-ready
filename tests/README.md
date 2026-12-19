# 서버 인수 테스트

[시나리오](../docs/scenarios.md)의 지점 가, 2026-12-16 16시 입실, 객실 1203·1205호를 사용한다. 사건 시각과 변형 순서는 해당 행을 따른다. 준비 정책은 [요구사항](../docs/requirements.md), 관측 지점은 [설계](../docs/design.md)를 참조한다.

## B등급 대체 객실과 승인 후 순환 (#499)

SC-61·TC-61·AC-61은 `python -B -m pytest -q --tb=short tests/e2e/test_spare_rooms.py`로 확인한다. 신규·기존 당일 예제에서 서울 1318호·부산 919호의 등급·정비·빈 배정과 비예제 보존을 확인한다. 모의 원본에 승인 배정·권한·안내를 기록한 후 재등록과 다음 다섯 사건 단계를 실행해 배정 보존, 지점별 활성 예약 20건과 외부 사건 7종을 확인한다. 별도 Compose 검사 `RUN_PROFILE_CHECK=1 python -B -m pytest -q tests/example_upgrade.py`는 예제 40건과 객실 43개를 대조한다.

## 모의 외부 이벤트와 알림 센터 (#480·#492)

SC-58·TC-58·AC-58은 [U12 검사](e2e/test_notifications.py)와 [Compose 실습 검사](example_notifications.py)의 test_live_notifications로 확인한다. 첫 검사는 지점 권한, 빈 응답, 내부 이벤트 제외, 수신 시각 동률 정렬과 최신 30건의 공개 필드를 확인한다. 두 번째 검사는 임시 프로젝트에서 서울·부산 각각 활성 20건, 약 100초 주기의 발신·수신 버전과 지점별 U12 최근 30건을 대조한다. 두 지점의 알림 센터에서 외부 이벤트 7종과 정비 4상태를 확인하고 수리, 교환 전 권한 회수와 새 배정의 발급·안내, 취소·보충 원본을 검사한다. 모바일 너비에서 운영자가 키보드로 센터를 열어 모두 읽은 후 다음 알림이 자동으로 도착하는지 확인하고 재기동 후 예약 건수를 다시 확인한다.

저장소 루트에서 JDK 21, Docker, Python 및 [화면 검사 의존성](operator_ui/requirements.txt)과 Chromium을 준비한다.

```sh
bash tools/e2e/run.sh -k test_u12_notifications
RUN_PROFILE_CHECK=1 python -B -m pytest -q tests/example_notifications.py
```

## 외부 호출과 데이터베이스 경계 (#272)

JDK 21과 Docker에서 `cd backend && ./gradlew test --tests stayready.IoBoundaryTests`로 [releaseBeforeQuerySubmitAndRecovery](kotlin/IoBoundaryTests.kt)를 실행한다. SC-42·AC-42 입실 검사와 SC-04·05·44의 인계 및 조회 복구에서 모의 HTTP 응답을 보류한 동안 Hikari 활성 연결이 0인지 검사한다. 별도 연결로 예약·검사·변경 행을 잠그고 인계 및 복구 때는 작업·시도 행도 FOR UPDATE NOWAIT로 잠근 뒤 롤백한다. 부모와 출입 조회 자식의 트랜잭션 부재, 회수 PUT 1건과 성공 확인 GET 1건을 확인한다.

같은 디렉터리에서 `./gradlew test --tests stayready.ApprovalTests --tests stayready.ReservationCancellationTests --tests stayready.EventStoreTests --tests stayready.OperationExecutorTests --tests stayready.CheckExecutorTests`로 SC-03 선점, SC-06 취소와 인계 순서, 원자적 발행과 중복 방지, 시도 및 세대 재검증을 회귀 검사한다.

## 대기열 인덱스 비교 (#457)

SC/AC-01·07·30 검증은 저장소 루트에서 `RUN_SQL_SCALE=1 python -B -m pytest -qs tests/queue_scale.py`로 실행한다. 격리 MySQL에서 원본 테이블 구조를 복제하고 100건 제한 조회의 실행 계획과 구간별 삽입 시간을 기록한다. 1천·1만·10만 건, 대기 비중 0·1·50%를 비교한다. 첫 실행을 제외한 20회 SQL 시간 중 19번째 값이 p95다.

10만 건에서 대기 비율 1%인 로컬 비교에서 검사와 배치 모두 전체 탐색 대신 상태 인덱스를 사용했다. 검사 첫 페이지 p95는 14.572→0.388ms, 배치는 12.002→0.099ms였다. 9만 건 일괄 추가는 각각 1.289→1.407초, 0.342→0.480초로 늘었다. 같은 환경의 단일 실행이므로 쓰기 비용은 재측정한다.

### 기존 MySQL 인덱스 적용 (#457)

신규 Compose는 schema.sql에서 생성한다. 기존 프로젝트는 쓰기를 멈추고 여유 디스크를 확인한 뒤 다음 명령으로 적용한다. 동일 이름과 열 순서가 있으면 건너뛴다. 이름만 같고 열이 다르면 자동 교체하지 않고 오류로 중단한다.

```sh
docker compose exec -T database sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u stayready stayready' < database/queue-indexes.sql
```

## 연결 풀 포화 복구 (#267)

SC-55 → AC-55 → [PoolRecoveryTests](kotlin/PoolRecoveryTests.kt)를 Docker와 JDK 21에서 `cd backend && ./gradlew test --tests stayready.PoolRecoveryTests`로 실행한다. defaultBudget과 invalidSettings는 기본값과 잘못된 입력 거부를 검사한다. concurrentReadAndWorkerRecover는 MySQL 연결 두 개를 모두 점유한 상태에서 당일 예약 조회와 정비 검사 명령을 동시에 실행한다. 두 요청의 획득 실패 후 점유를 해제하고 같은 서버에서 준비 완료 조회, 주의 단계 처리와 재검사 후 알림 이벤트 한 건을 확인한다. 모의 원본과 서울 시각 14시 00분 01초를 사용한다.

## 평가 실행 사전 검증 (#303)

SC-19 · AC-19 · U11의 [화면 관측 예시](operator_ui/test_evaluation.py)를 [TC-19 정답표](../docs/requirements.md#지표-검산)와 대조한다. 루트에서 `python -B -m pytest tests/operator_ui/test_evaluation.py -q` 정상 15건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_evaluation.py -q` 오류 15건 실패를 기대한다.

평가자가 실행 ID로 열면 표본 10건과 두 운영 방식이 구분되고 예외 중심 방식의 다섯 지표는 8/10, 80/100, 2/4, 1/4, 1/6이다. 분모 0은 산출 불가다. 별도 경계 표본에서는 취소 D 제외 정시 완료 2/3과 A 오안내·C 미탐을 확인한다. 운영자 403과 일부 지점 평가자 404에는 기존 결과가 없어야 한다. 구현 후 키보드로 실행을 열고 결과·분모 0·거부 화면에서 제목, 이름 있는 비교 표와 오류 알림, 좁은 화면의 가림 여부를 브라우저 및 ARIA로 확인한다.

## 당일 집계 사전 검증 (#287)

[정적 인수 예시](operator_ui/test_summary.py)에서 SC-01·07 → AC-01·07의 준비 여부와 우선순위 분리, SC-11 → AC-11의 긴급 필터 진입과 전체 집계 유지, SC-13 → AC-13의 서울 자정 갱신 및 조회 실패를 확인한다. 저장소 루트에서 `python -B -m pytest tests/operator_ui/test_summary.py -q`로 정상 예시 6건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_summary.py -q`로 위반 예시 6건 실패를 확인한다. 실제 화면과 요청은 구현 후 별도로 검증한다.

## 공통 화면 상태 사전 검증 (#285)

SC-01·08·11 · AC-01·08·11의 test_visible_state와 test_retry_replaces_failure는 조회 중, 빈 목록, 오류, 재시도 성공 및 후보 없음의 문구를 대조한다. test_shared_mock_data와 test_no_external_requests는 가상 데이터 불일치와 외부 요청을 탐지한다.

`python -B -m pytest tests/operator_ui/test_states.py -q`는 정상 8건 통과, 같은 명령 앞에 `SR_SAMPLE=invalid`를 붙이면 위반 8건 실패를 기대한다. 정적 관측 예시의 검출력만 확인하며 실제 제품 동작은 구현 후 별도로 검사한다.

## 누적 수신 이력 탐색 (#462)

신규 Compose와 HTTP 인수 환경은 [미처리 키 SQL](../database/pending.sql)을 초기화 시 적용한다. 기존 DB는 적용 전까지 이력 대조 방식으로 계속 작동한다. 전환이 필요하면 서버와 모의 서비스 등 쓰기 주체를 모두 정지하고 백업한 뒤 해당 DB에서 트리거·뷰 생성 권한이 있는 관리 계정으로 파일 전체를 실행한다. 오류를 무시하고 다음 문장으로 진행하지 않는다. 이력은 유지하고 미처리 키만 재구성한다. 오류가 있으면 원인을 해결한 후 파일 처음부터 재실행한다. 완료 후 아래 쿼리로 두 구독자의 누락이 0건인지 확인하고 서버를 다시 기동한다. 이전 방식으로 돌아가려면 서버를 정지하고 준비 뷰만 제거한 뒤 재기동한다.

```sql
SELECT COUNT(*) AS missing
FROM event_inbox i
JOIN (SELECT 'readiness' AS id UNION ALL SELECT 'room-change') s ON i.producer<>s.id
LEFT JOIN subscriber_receipt r ON r.subscriber=s.id AND r.producer=i.producer AND r.event_id=i.event_id
LEFT JOIN subscriber_pending_ready p ON p.subscriber=s.id AND p.producer=i.producer AND p.event_id=i.event_id
WHERE r.event_id IS NULL AND p.event_id IS NULL;
```

SC/AC-02·04·06 검증은 저장소 루트에서 `RUN_SQL_SCALE=1 python -B -m pytest -qs tests/inbox_scale.py`로 실행한다. 격리 MySQL에서 pms 이력 1천·1만·10만 건에 미처리 0건 및 3건을 두고 readiness 구독자의 첫 페이지를 조회한다. 첫 실행을 제외한 20회 SQL 시간 중 19번째 값과 EXPLAIN ANALYZE를 기록한다. 재생·격리 검사는 아래 구독자별 복구 절차를 따른다.

로컬 MySQL에서 완료 이력 10만 건을 두고 측정한 첫 페이지 p95는 미처리 0건에서 235.663ms → 2.003ms, 3건에서 241.213ms → 0.656ms였다. 변경 후 1건을 잠그는 조회는 0.099ms였다. 트리거가 쓰기마다 키를 갱신하며 미처리 건수가 많으면 추가 공간이 필요하다.

## 구독자별 Inbox 복구 (#262)

SC-53 → AC-53 → [InboxRecoveryTests](kotlin/InboxRecoveryTests.kt)의 `isolatedRetriesSurviveRestart`는 실패 롤백, 다른 구독자와 예약, 재시도 경계, 격리와 단건 해제를 검사한다. `olderWebhookCannotReplaceRecoveredVersion`은 웹훅 재시도 시 구버전의 효과가 없는지 확인한다. JDK 21과 Docker에서 `cd backend && ./gradlew test --tests stayready.InboxRecoveryTests`로 실행한다.

### 운영 경로의 화면과 키보드 (#297)

SC-01·02·03 / AC-01·02·03의 [화면 관측 예시](operator_ui/test_responsive.py)는 [화면 검토 기준](../docs/ui-review.md)의 여섯 크기에서 가로 넘침·잘림·버튼 겹침·모달 이탈과 axe 위반을 구분한다. SC-01은 키보드로 정상 예약을 열고 승인 없이 목록으로 복귀한다. SC-02·03은 키보드로 후보 선택 후 승인 검토, 취소와 승인 사이의 Tab 순환, Escape 후 초점 복귀, 재진입과 승인 한 번을 확인한다. SC-03은 409 뒤 기존 선택을 지우고 후보를 다시 읽으며 자동 승인하지 않는다.

루트에서 `python -B -m pytest tests/operator_ui/test_responsive.py -q`로 정상 18건 통과, 앞에 `SR_SAMPLE=invalid`를 붙이면 위반 18건 실패를 기대한다. 관측값을 모의한 사전 단언이다. 실제 브라우저에서는 각 크기에서 같은 경로를 키보드만으로 실행하고 레이아웃 및 axe 결과를 별도로 기록한다.

## 당일 목록 사전 검증 (#288)

[정적 인수 예시](operator_ui/test_arrivals.py)에서 SC-01·07 → AC-01·07의 준비 상태와 정비 지연 우선순위, SC-11 → AC-11의 필터 변경과 커서 초기화·상세 복귀·빈 결과·200건 목록 선택, SC-13 → AC-13의 당일 유효 예약만 표시하는 조건을 확인한다. 저장소 루트에서 `python -B -m pytest tests/operator_ui/test_arrivals.py -q`로 정상 예시 10건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_arrivals.py -q`로 위반 예시 10건 실패를 확인한다. 실제 화면과 요청은 구현 후 별도로 검증한다.

## 운영 화면 상태 동기화 (#296)

SC-02·06·11·13·30의 정상 및 위반 예시는 `python -B -m pytest tests/operator_ui/test_sync.py -q`로 확인한다. SR_SAMPLE=invalid에서는 16개 위반이 검출되어야 한다. frontend에서 `npx playwright test sync.spec.ts`로 승인·취소·재검사 이후 집계와 이력, 지점 전환과 지연 응답을 검증한다.

## 외부 사건 화면 갱신 사전 검증 (#335)

[관측 예시](operator_ui/test_refresh.py)에서 SC-02·07 → AC-02·07은 U02~U05의 완료 후 5초 간격, 동일 키 중복 방지, 최초 포함 60초 미만 12회 상한과 정상 환경의 7초 이내 상태 전환을 검사한다. SC-11 → AC-11은 숨김·오프라인 복귀, 이탈과 지점 전환 시 지연 응답 폐기, 필터·승인 선택 유지와 자동 명령 금지, U06·U08 기한을 확인한다.

루트에서 `python -B -m pytest tests/operator_ui/test_refresh.py -q`로 정상 예시 30건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_refresh.py -q`로 위반 예시 30건 실패를 확인한다. 실제 요청 수와 승인 창 초점·잠금, 화면 잔류는 구현 후 가짜 타이머와 Playwright로 검증한다.

### 제품 화면의 상태별 비교 범위 (#298)

루트에서 `python -B -m pytest tests/operator_ui/test_visual_coverage.py -q`를 실행한다. [화면 검토 기준](../docs/ui-review.md)의 여섯 크기마다 제품 PNG 크기와 ARIA 상태를 대조한다. SC-01·AC-01은 정상·조회 중·빈 목록·조회 실패·긴 예약 문구(예약을 포함한 ARIA 한 줄 64자 이상)·200건 목록, SC-02·AC-02는 긴급 필터와 승인 모달, SC-03·AC-03은 승인 충돌, SC-08·AC-08은 후보 없음을 확인한다. 예제 전용 fixture- 파일은 제품 기준으로 세지 않는다. 실제 화면과의 픽셀·ARIA 비교 및 배치 검사는 frontend/에서 `npm run ui`로 수행한다.

## 정기 검사와 긴 처리 이력 (#478)

SC-11·58 → AC-11·58의 [사건 이력](e2e/test_event_history.py) test_event_history는 7종 웹훅의 재전송과 같은 ID를 쓰는 서로 다른 발신자를 포함한다. U05 한 건씩 페이지를 넘기며 U12의 발신자·ID·시각·이전과 새 객실을 대조한다. 정비 수신 후 객실 배정을 바꿔도 다른 예약과 지점에는 사건이 노출되지 않는다. 내부 성공과 취소는 중복되지 않고 실패가 남는다. test_scheduled_history는 U05에 수동 검사와 실패만 보이며 감사 기록을 조회로 변경하지 않음을 확인한다.

```sh
bash tools/e2e/run.sh -k 'test_event_history or test_scheduled_history'
```

SC-11·AC-11의 [검사 이력](e2e/test_history_checks.py)은 가상 시각을 1초씩 전진시키고 별도 이벤트를 유발하는 발송·구독을 보류한다. 감사 원장에서는 정기 검사 때 같은 결과의 중복만 생략하고 미준비 사유 변경·수동 검사·준비 완료 전환을 기록해야 한다. [목록 검사](history_scroll.py)는 서울 SAMPLE-1203 상세에서 이력 응답만 50건과 10건으로 대체한다. U05의 첫 세 건은 정비 알림 하나의 단계별 기록이다. 최신순으로 ‘정비 담당자 알림’과 성공·진행 중·예정이 각각 보이고 내부 코드가 노출되지 않아야 한다. 여섯 크기에서 키보드로 마지막 항목에 도달하고 더 보기 전후에 문서 높이가 같아야 한다.

저장소 루트에서 HTTP 인수 환경과 기본 Compose 예제를 각각 준비한다. 화면 검사에는 Python Playwright와 Chromium이 필요하다.

```sh
bash tools/e2e/run.sh -k test_scheduled_history
HISTORY_ORIGIN=http://127.0.0.1:3000 python -B -m pytest -q tests/history_scroll.py
```

## 예약 이력 사전 검증 (#290)

[U05 예시](operator_ui/test_history.py)는 SC-02·04·06·26 → AC-02·04·06·26의 최신순 시각·결과, 커서, 회수 미확인과 후속 보류, 취소 전 이력, 유실 후 작업별 성공 1회와 독립 재조회를 검사한다. 루트에서 `python -B -m pytest tests/operator_ui/test_history.py -q` 정상 9건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_history.py -q` 위반 9건 실패를 기대한다. 정적 예시이며 실제 타임라인과 다음 페이지 버튼의 접근성은 구현 후 확인한다.

## 조회 수명 사전 검증 (#284)

SC-11 · AC-11의 test_late_property_response와 test_request_identity는 늦은 지점 응답 폐기와 조회 키별 중복 방지를 검사한다. SC-06 · AC-06의 test_cancel_invalidates_all_pages와 test_poll_stops는 취소 후 잔존 데이터와 종료 후 요청을 탐지한다. SC-13 · AC-13의 test_reconnect_reads_current_day는 날짜 변경 후 재접속 시 당일 목록을 대조한다.

`python -B -m pytest tests/operator_ui/test_cache.py -q`는 정상 9건 통과, 같은 명령 앞에 `SR_SAMPLE=invalid`를 붙이면 위반 9건 실패를 기대한다. 정적 관측 예시의 검출력만 확인하며 실제 제품 동작은 구현 후 별도로 검사한다.

## 객실 변경 승인 사전 검증 (#293)

SC-03·21·32 / AC-03·21·32의 경합 후 후보 교체, 응답 유실 복구 순서, 503 자동 재승인 금지와 승인 이력 보존을 확인한다. 루트에서 `python -B -m pytest tests/operator_ui/test_recovery.py -q`로 정적 예시 14건이 통과하고 `SR_SAMPLE=invalid`를 지정하면 14건이 실패해야 한다. 실제 호출과 화면은 브라우저 검사에서 확인한다.

[U09 관측 예시](operator_ui/test_approval.py)의 SC-02 → AC-02는 후보 선택과 대화상자 열기·취소·Escape 시 PUT 0건, 확인 후 연속 클릭 시 선택 제안 URI와 버전 12로 PUT 1건, 200·201 승인 기록과 최종 배정 완료의 구분을 확인한다. SC-03 → AC-03은 예약 버전 변경 시 기존 제안 승인 차단을 검사한다.

저장소 루트에서 `python -B -m pytest tests/operator_ui/test_approval.py -q`로 정상 10건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_approval.py -q`로 위반 10건 실패를 기대한다. 정적 예시이며 구현 후 브라우저에서 확인창의 접근성 이름·초점 복귀, 요청 횟수와 본문, 승인 결과 알림을 검증한다.

SC-02·04·12·25 / AC-02·04·12·25의 회수 미확인·발급 실패 시 보류, 발송 후 최종 판정과 자동 조회 종료을 확인한다. 루트에서 `python -B -m pytest tests/operator_ui/test_progress.py -q`로 정적 예시 18건이 통과하고 `SR_SAMPLE=invalid`를 지정하면 18건이 실패해야 한다. 실제 호출과 화면은 브라우저 검사에서 확인한다.

## 대체 객실 후보 사전 검증 (#292)

[후보 관측 예시](operator_ui/test_candidates.py)의 SC-02·16 → AC-02·16은 현재 객실과 추천 객실 레이블, 활성 변경·제안·객실·기대 버전, 만료된 후보 선택 차단과 상세 복귀를 확인한다. SC-08 → AC-08은 다섯 가지 부적격 사유별로 긴급 표시, 승인 버튼 부재와 재조회 GET만 관측되는지 검사한다.

저장소 루트에서 `python -B -m pytest tests/operator_ui/test_candidates.py -q`로 정상 13건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_candidates.py -q`로 위반 13건 실패를 기대한다. 정적 예시이며 실제 U06 응답과 화면·접근성은 구현 후 브라우저로 검증한다.

## 검사 대기열 조회 한도 (#456)

지속 추가 중에도 첫 페이지를 가져왔을 때의 마지막 키까지만 탐색한다. 경계에 도달하면 앞쪽에서 늦게 커밋되거나 재시도할 후보를 다시 읽는다.

`cd backend && RUN_CHECK_SCALE=1 ./gradlew test --rerun --tests stayready.CheckExecutorTests.measureQueue`로 격리 MySQL에서 전체 조회와 새 큐의 첫 작업을 교대로 4회 실행한다. 각 방식의 첫 표본을 제외한 3회 중앙값을 비교했다. 구세대 검사 한 건을 종료하는 실행 스레드의 할당량이며, DB 힙이나 전체 프로세스 최대 메모리와는 구분한다. 0건은 빈 조회다. 추가 인덱스 적용 전 수치다.

| 대기 | 기존 μs | 변경 μs | 기존 바이트 | 변경 바이트 |
|---:|---:|---:|---:|---:|
| 0 | 181 | 247 | 8568 | 9312 |
| 1000 | 3706 | 3795 | 535232 | 177000 |
| 100000 | 73229 | 61306 | 39568080 | 176744 |

`sh tests/measure_check_queue.sh`는 격리 DB에서 대기 10만·1천·0건을 준비하고 각 조건에서 전체 조회와 첫 페이지 조회를 차례로 실행한다. 열은 대기 수, 반환 행, 탭 구분 결과 바이트, 서버 실행 시간(μs)이다. 변경 전 스키마에서 각각 788895→3192, 5893→3192, 0→0바이트였다. 한 번의 SQL 측정이며 결과 크기는 JVM 힙 사용량과 구별한다. `cd backend && ./gradlew test --tests stayready.CheckExecutorTests --tests stayready.CheckPollingTests`로 공유 큐 경계와 중복 탐색 중단을 확인한다.

SC/AC-01·07·30 검증은 저장소 루트에서 `python -B -m pytest -q tests/check_page.py`로 실행한다. 조회문에서 정렬과 반환 한도를 확인한다. 실행 중인 선두 작업 건너뛰기와 세대별 중복 방지는 별도 백엔드 검사로 확인한다.

## 수동 재검사 사전 검증 (#291)

[U07·U08 예시](operator_ui/test_recheck.py)는 SC-30 → AC-30의 Idempotency-Key와 Location 재사용, 새 검사 분리, 본문 없는 단일 제출, pending 조회와 완료·제외 시 중단 및 목록·상세 갱신, 타 지점 404를 확인한다. 루트에서 `python -B -m pytest tests/operator_ui/test_recheck.py -q` 정상 12건 통과, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_recheck.py -q` 위반 12건 실패를 기대한다. 정적 예시이며 실제 요청과 진행 상태 알림은 구현 후 브라우저에서 검증한다.

## 예약 상세 사전 검증 (#289)

[U04 인수 예시](operator_ui/test_detail.py)에서 SC-01 → AC-01은 `test_ready_detail`로 다섯 조건과 시각, 불필요한 조치 부재를 검사한다. SC-09·15 → AC-09·15는 `test_unmet_condition_evidence`와 `test_unknown_keeps_server_verdict_and_action`으로 실패와 미확인, 조건별 근거 및 서버 권장 조치를 확인한다. `test_return_to_filtered_list`는 404와 취소를 구별하고 목록 필터를 유지한다.

저장소 루트에서 `python -B -m pytest tests/operator_ui/test_detail.py -q`로 정적 정상 예시 10건 통과를, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_detail.py -q`로 위반 예시 10건 실패를 확인한다. 실제 화면과 요청은 구현 후 검증한다.

## 지점 선택 사전 검증 (#286)

[지점 선택 예시](operator_ui/test_properties.py)에서 SC-11 → AC-11은 `test_select_second_page_property`와 `test_recheck_access_before_arrivals`로 다음 커서 선택 및 직접 진입·새로고침 시 권한 확인 순서를 검사한다. `test_empty_and_forbidden_are_distinct`와 `test_unlisted_property_never_discloses_bookings`는 빈 목록과 403 구별, 미허용 지점의 예약 비노출을 확인한다. SC-24 → AC-24는 `test_switch_removes_previous_booking_even_for_same_room_number`로 같은 객실 번호를 가진 지점 간 전환과 지연 응답을 확인한다.

저장소 루트에서 `python -B -m pytest tests/operator_ui/test_properties.py -q`로 정상 예시 8건 통과를, `SR_SAMPLE=invalid python -B -m pytest tests/operator_ui/test_properties.py -q`로 위반 예시 8건 실패를 확인한다. 정적 예시이며 실제 화면과 요청은 구현 후 별도로 검사한다.

## 구현 전 검증

저장소 루트에서 pytest 환경을 사용한다. [설치 방법](e2e/README.md)의 가상 환경에서 아래 명령을 실행한다.

```sh
python -m pytest tests/test_acceptance.py -q
SR_SAMPLE=invalid python -m pytest tests/test_acceptance.py -q --tb=short
```

첫 명령은 58건 통과, 둘째는 같은 58개 ID 각각에 AssertionError를 기대한다. 개별 실행 시 아래 표의 경로를 작은따옴표로 감싸 파일 경로 대신 넣는다. 예를 들어 다음은 회수 보류 중 잘못된 권한 준비를 검출한다.

```sh
SR_SAMPLE=invalid python -m pytest 'tests/test_acceptance.py::test_observation[TC-04]' -q
```

각 사례는 관측된 상태와 외부 효과를 기록한 정적 표본, 위반 시 덮어쓸 필드, 두 표본에 공통 적용할 판정식 순이다. 배열은 시나리오 순서로 나열한 관측값이다. 예를 들어 TC-07의 levels는 경계 시각 여섯 개에 대응하고 TC-35의 metrics는 정시·시간 감소·자동 해결·미탐·오탐 순서의 분자와 분모다. 위반 표본은 명령 추가, 중복 성공, 잘못된 객실, 시간 경계 오류 등을 주입한다. HTTP 서버, DB, 실제 시간 이동이나 화면을 사용하지 않으므로 이 결과는 검사 자체의 검출력만 보여 준다.

## 운영 화면 브라우저 인수 예시 (#280)

Python 가상 환경에서 저장소 루트 기준으로 실행한다. 각각 10건을 수집한다.

```sh
python -m pip install -r tests/operator_ui/requirements.txt
python -m playwright install chromium
python -m pytest tests/operator_ui/test_operator.py -q
SR_SAMPLE=invalid python -m pytest tests/operator_ui/test_operator.py -q --tb=short
SR_SAMPLE=duplicate python -m pytest tests/operator_ui/test_operator.py -q --tb=short
SR_CAPTURE_DIR="$(mktemp -d)" python -m pytest tests/operator_ui/test_operator.py -q
```

[브라우저 테스트](operator_ui/test_operator.py)의 `test_operator`는 가상 동작 버튼에서 Enter를 눌러 미리 정한 요청과 결과 문구를 재생한다. 정상 예시는 10건 통과하고 화면 문구를 바꾼 invalid와 마지막 요청을 추가한 duplicate는 각각 10건 실패해야 한다. 브라우저 시작 오류와 수집 실패는 제외한다. 캡처 실행은 여섯 크기에서 60건을 수집하고 PNG와 ARIA를 지정한 디렉터리에 저장한다.

| 시나리오와 조건 | 테스트 매개변수 | 관찰 지점 |
|---|---|---|
| SC-01 · AC-01 | ready | 상세와 이력, 준비 완료와 승인 부재 |
| SC-02 · AC-02 | approved, lost | 1205호 승인 PUT 1회, 처리 이력에서 자동 재검증 숨김 또는 응답 유실 후 승인 GET과 진행 조회 |
| SC-03 · AC-03 | taken | 409 이후 상세와 후보 재조회, 승인 반복 금지 |
| SC-04 · AC-04 | revoke | 회수 확인 전 긴급과 안내 보류 |
| SC-06 · AC-06 | cancel | 취소 후 0건과 쓰기 요청 부재 |
| SC-11 · AC-11 | switch, empty | 가의 목록 응답을 나보다 늦게 전달, 나의 집계와 예약만 표시, 빈 필터 결과 |
| SC-30 · AC-30 | expired, excluded | 같은 키와 Location으로 재생 후 미확인, 검사 도중 취소 시 제외 |

제품 화면이 없어 이 단계는 단언이 위반을 검출하는지만 확인한다. 실제 API 응답 해석, 화면 전환, 승인 대화상자와 중복 클릭 방지, 서버 부작용 및 접근성은 구현 후 별도 검증한다. 캡처는 제품의 기준 이미지로 사용하지 않는다.

## 공통 화면 요소 사전 검증 (#282)

SC-02 · AC-02의 test_keyboard_roundtrip은 열기 전, Enter, Tab 두 번, Escape 직후의 초점 순서를 검사한다. SC-01·02·07 · AC-01·02·07의 test_distinct_badges는 준비와 우선순위 텍스트를 각각 확인한다. test_long_reason은 폭 360·390px의 120자 사유가 잘리거나 버튼을 가리지 않는지 확인한다.

`python -B -m pytest tests/operator_ui/test_components.py -q`는 정상 6건 통과, 같은 명령 앞에 `SR_SAMPLE=invalid`를 붙이면 위반 6건 실패를 기대한다. 정적 관측 예시로 단언만 검증하며 실제 브라우저·Storybook 검사는 구현 후 별도로 실행한다.

## 시나리오별 명령 대상

| 시나리오 | 인수 조건 | 사례 | pytest 경로 |
|---|---|---|---|
| SC-01 | AC-01 | 기본 A | `tests/test_acceptance.py::test_observation[TC-01]` |
| SC-02 | AC-02 | 정상 후보 | `tests/test_acceptance.py::test_observation[TC-02]` |
| SC-03 | AC-03 | 추천 완료 | `tests/test_acceptance.py::test_observation[TC-03]` |
| SC-04 | AC-04 | 변경 승인 | `tests/test_acceptance.py::test_observation[TC-04]` |
| SC-05 | AC-05 | 변경 안내 중 | `tests/test_acceptance.py::test_observation[TC-05]` |
| SC-06 | AC-06 | 발송 대기 | `tests/test_acceptance.py::test_observation[TC-06]` |
| SC-07 | AC-07 | 정비 지연 | `tests/test_acceptance.py::test_observation[TC-07]` |
| SC-08 | AC-08 | 고장 접수 | `tests/test_acceptance.py::test_observation[TC-08]` |
| SC-09 | AC-09 | 기본 A | `tests/test_acceptance.py::test_observation[TC-09]` |
| SC-10 | AC-10 | 완료 판정 | `tests/test_acceptance.py::test_observation[TC-10]` |
| SC-11 | AC-11 | 복수 지점 | `tests/test_acceptance.py::test_observation[TC-11]` |
| SC-12 | AC-12 | 발급 대기 | `tests/test_acceptance.py::test_observation[TC-12]` |
| SC-13 | AC-13 | 현지 정오 | `tests/test_acceptance.py::test_observation[TC-13]` |
| SC-14 | AC-14 | 주기 중지 | `tests/test_acceptance.py::test_observation[TC-14]` |
| SC-15 | AC-15 | 기본 A | `tests/test_acceptance.py::test_observation[TC-15]` |
| SC-16 | AC-16 | 이틀 숙박 | `tests/test_acceptance.py::test_observation[TC-16]` |
| SC-17 | AC-17 | 객실 변경 | `tests/test_acceptance.py::test_observation[TC-17]` |
| SC-18 | AC-18 | 변경 승인 | `tests/test_acceptance.py::test_observation[TC-18]` |
| SC-19 | AC-19 | 고정 정답표 | `tests/test_acceptance.py::test_observation[TC-19]` |
| SC-20 | AC-20 | 이틀 숙박 | `tests/test_acceptance.py::test_observation[TC-20]` |
| SC-21 | AC-21 | 추천 완료 | `tests/test_acceptance.py::test_observation[TC-21]` |
| SC-22 | AC-22 | 재배정 | `tests/test_acceptance.py::test_observation[TC-22]` |
| SC-23 | AC-23 | 재시도 대기 | `tests/test_acceptance.py::test_observation[TC-23]` |
| SC-24 | AC-24 | 복수 지점 | `tests/test_acceptance.py::test_observation[TC-24]` |
| SC-25 | AC-25 | 변경 안내 성공 | `tests/test_acceptance.py::test_observation[TC-25]` |
| SC-26 | AC-26 | SC-02 | `tests/test_acceptance.py::test_observation[TC-26]` |
| SC-27 | AC-27 | 배정 문제 | `tests/test_acceptance.py::test_observation[TC-27]` |
| SC-28 | AC-28 | 일시 실패 | `tests/test_acceptance.py::test_observation[TC-28]` |
| SC-29 | AC-29 | 출입 요청 대기 | `tests/test_acceptance.py::test_observation[TC-29]` |
| SC-30 | AC-30 | 검사 가능 | `tests/test_acceptance.py::test_observation[TC-30]` |
| SC-31 | AC-31 | 검수 철회 | `tests/test_acceptance.py::test_observation[TC-31]` |
| SC-32 | AC-32 | 승인 성공 | `tests/test_acceptance.py::test_observation[TC-32]` |
| SC-33 | AC-33 | 발행 준비 | `tests/test_acceptance.py::test_observation[TC-33]` |
| SC-34 | AC-34 | 정비 지연 | `tests/test_acceptance.py::test_observation[TC-34]` |
| SC-35 | AC-35 | 비교 표본 | `tests/test_acceptance.py::test_observation[TC-35]` |
| SC-36 | AC-36 | 지점 제한 계정 | `tests/test_acceptance.py::test_observation[TC-36]` |
| SC-37 | AC-37 | 모의 원본 | `tests/test_acceptance.py::test_observation[TC-37]` |
| SC-38 | AC-38 | 변경 진행 | `tests/test_acceptance.py::test_observation[TC-38]` |
| SC-39 | AC-39 | 원본 변경 | `tests/test_acceptance.py::test_observation[TC-39]` |
| SC-40 | AC-40 | 복수 발신자 | `tests/test_acceptance.py::test_observation[TC-40]` |
| SC-41 | AC-41 | 웹훅 수신 대기 | `tests/test_acceptance.py::test_observation[TC-41]` |
| SC-42 | AC-42 | 검사 중 | `tests/test_acceptance.py::test_observation[TC-42]` |
| SC-43 | AC-43 | 권한 목록 조회 중 | `tests/test_acceptance.py::test_observation[TC-43]` |
| SC-44 | AC-44 | 재평가 요청 | `tests/test_acceptance.py::test_observation[TC-44]` |
| SC-45 | AC-45 | TC-35 | `tests/test_acceptance.py::test_observation[TC-45]` |
| SC-46 | AC-46 | 발급 요청 | `tests/test_acceptance.py::test_observation[TC-46]` |
| SC-47 | AC-47 | 검사 가능 | `tests/test_acceptance.py::test_observation[TC-47]` |
| SC-48 | AC-48 | 가용 후보 | `tests/test_acceptance.py::test_observation[TC-48]` |
| SC-49 | AC-49 | 변경 안내 성공 | `tests/test_acceptance.py::test_observation[TC-49]` |
| SC-50 | AC-50 | 추천 완료 | `tests/test_acceptance.py::test_observation[TC-50]` |

## MVC 요청과 서버 수명 (#266)

SC-54 → AC-54 → [MvcVirtualThreadTests](kotlin/MvcVirtualThreadTests.kt)의 `mvcThreadModeAndLifecycle`을 JDK 21 및 Docker 환경에서 `cd backend && ./gradlew test --tests stayready.MvcVirtualThreadTests`로 실행한다. 동일한 가상 예약의 U04 정상·오류 응답과 MVC 인터셉터의 스레드 관측값을 비교한다. 가상 스레드 비활성 서버와 기본 서버에서 유휴 중 테스트용 주기 작업의 실행과 종료 후 중단을 확인한다.

## 경합과 격리

실제 통합 환경에서는 [실행기와 MySQL 준비](e2e/README.md) 후 `python -m pytest tests/e2e -q`로 전체 회귀를 실행한다. 아래는 대표 대조 경로다. 실행기가 없는 상태의 연결 실패, 수집만 성공한 결과, 건너뛴 검사는 제품 검증에 포함하지 않는다.

| ID | 사전 검사 | HTTP 및 MySQL 대조 |
|---|---|---|
| X01 | `tests/test_acceptance.py::test_observation[X01]` | `tests/e2e/test_operator.py::test_u09_x01_competing_candidates` |
| X02 | `tests/test_acceptance.py::test_observation[X02]` | `tests/e2e/test_operator.py::test_u06_x02_proposal_ownership` |
| X03 | `tests/test_acceptance.py::test_observation[X03]` | `tests/e2e/test_operator.py::test_u07_x03_request_key_scopes` |
| X04 | `tests/test_acceptance.py::test_observation[X04]` | `tests/e2e/test_operator.py::test_x04_local_midnight` |
| X05 | `tests/test_acceptance.py::test_observation[X05]` | `tests/e2e/test_webhooks.py::test_webhook_validation` |
| X06 | `tests/test_acceptance.py::test_observation[X06]` | `tests/e2e/test_webhooks.py::test_fault_revokes_old_grant_while_operator_withholds_approval` |
| X07 | `tests/test_acceptance.py::test_observation[X07]` | `tests/e2e/test_services.py::test_housekeeping_recurrence` |
| X08 | `tests/test_acceptance.py::test_observation[X08]` | `tests/e2e/test_services.py::test_unknown_lookup_failure_never_dispatches_retry` |

## 외부 서비스별 호출 제한 (#269)

SC-56 → AC-56 → [ServiceLimitTests](kotlin/ServiceLimitTests.kt)를 JDK 21에서 `cd backend && ./gradlew test --tests stayready.ServiceLimitTests`로 실행한다. `independentLimitsAndTimeout`은 네 서비스의 개별 한도와 대기 기한을, `cancellationRestoresPermits`는 대기·전송 중 취소와 허가 반환을 검사한다. `commandTimeoutAndLostReply`는 전송 전 만료와 접수 후 응답 유실 및 이력 확인을, `invalidSettingsRejected`는 잘못된 설정을 확인한다. SC-05·06의 영속화와 예약 취소 경합은 기존 통합 검사로 보완한다.

## U03·U04 조회 시점 판정

SC/AC-01·11 (#463)의 당일 목록은 `python -B -m pytest -q tests/arrival_page_bound.py`로 기존 전체 적재 호출이 제거됐는지 확인한다. E2E 환경에서 `python -B -m pytest -q tests/e2e/test_arrival_pages.py`로 같은 입실 시각의 예약 501건에 대해 31건씩 조회한 결과를 필터별 기대 순서와 대조하고 요약 및 잘못된 커서 사용을 확인한다. 정적 검사는 SQL 반환 행 수나 실행 비용을 측정하지 않는다.

JDK 21에서 `cd backend && RUN_ARRIVAL_SCALE=1 ./gradlew test --rerun --tests stayready.ArrivalScaleTests --info`로 첫 페이지의 SQL과 실행 계획을 비교한다. 관측 없는 당일 예약 10만 건에서 기존 10만 행과 변경 후 51행을 읽었다. 실행 스레드의 할당량은 189,819,352→123,064바이트였다. 새 실행 계획은 arrival_by_time 인덱스에서 예약을 제한한 뒤 관측을 결합한다. 관측이 여러 건이면 실제 결합 행 수는 늘어난다.

[규모별 HTTP 실험](scale.md)의 SCALE_DAYS=1, `-k 100000` 조건에서 첫 페이지 64회씩 3회 측정했다. 변경 전 요청 예외가 나온 조건에서 변경 후 오류는 0건이고 p95 중앙값은 22.8ms였다. 필터가 희소하거나 전체 요약을 요청하면 한 번에 읽는 행은 제한해도 하루 전체를 순회할 수 있다.

### 기존 MySQL 인덱스 적용 (#463)

신규 Compose는 schema.sql에서 생성한다. 기존 프로젝트는 쓰기를 멈추고 여유 디스크를 확인한 뒤 다음 명령으로 적용한다. 동일 이름과 열 순서가 있으면 건너뛴다. 이름만 같고 열이 다르면 자동 교체하지 않고 오류로 중단한다.

```sh
docker compose exec -T database sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u stayready stayready' < database/arrival-index.sql
```


SC-01·TC-01과 SC-10·TC-10의 목록·상세 비교는 `bash tools/e2e/run.sh -k test_u03_u04_current_assessment`로 재현한다. 입실 30분 전 정비 관측 후 119초와 120초, 만료 전 원본 조회 실패, 객실 미배정을 각각 검사한다. 목록과 상세의 준비 상태·우선순위·사유가 일치하고 상세의 권장 조치와 조건 상태가 맞아야 한다. 조회 전후 예약, 관측, 검사, 외부 작업은 동일해야 한다.

## 배치 조회 한도 (#461)

`cd backend && RUN_BATCH_SCALE=1 ./gradlew test --rerun --tests stayready.BatchPollingTests --info`는 실제 MySQL과 500ms 가상 주기로 비교한다. 유휴 60초 조회는 120→30회다. 1,001건을 한 번에 읽던 방식에서 11회로 분할해 최악의 첫 탐색은 0.5→2초, 마지막 완료는 0.5→7초로 늘어난다. 이 수치는 처리 비용을 제외한 주기 대기다. 분 경계 등록 직후에는 다음 주기에 탐색한다.
SC/AC-01·07 검증은 저장소 루트에서 `python -B -m pytest -q tests/batch_page.py`로 실행한다. 배치 대기 목록의 순서와 조회량 제한을 검사한다. 날짜 경계와 예외 처리는 tests/e2e/test_services.py의 batch 사례를 함께 실행한다.

## 워크플로와 입실 검사 실행기 (#268)

SC/AC-01~07 (#460)의 슬롯별 유휴 대기는 JDK 21로 `cd backend && ./gradlew test --tests stayready.ActiveSlotTests`를 실행해 확인한다. 준비 검사 웹훅이 연속으로 20회 활성일 때 유휴 확인 작업은 5~6회 실행돼야 한다. 실제 SQL 수와 지연은 다음과 같이 측정한다.

JDK 21과 Docker, tests/e2e/requirements.txt를 설치한 환경에서 저장소 루트에서 실행한다. 이전 버전과 비교할 때는 변경 후의 테스트 파일 절대 경로를 `probe`에 유지한 채 각 버전의 루트에서 해당 버전을 빌드하고 동일한 명령으로 실행한다.

```sh
probe="$PWD/tests/e2e/slot_load.py"
(cd backend && ./gradlew bootJar)
export E2E_START_COMMAND="python -B -m tools.e2e.stack"
export E2E_CONTROL_COMMAND="python -B -m tools.e2e.control"
RUN_SLOT_LOAD=1 python -B -m pytest -qs "$probe"
```

객실 변경 구독을 중지하고 예약이 없는 객실의 정비 웹훅을 준비 검사 구독이 처리할 때마다 다음 건을 전송한다. 수동 작업 실행은 호출하지 않는다. 8건 예열 후 60건에 대해 HTTP 전송 직전부터 처리 영수증 조회 성공까지의 p95를 측정한다. 관측 간격은 약 5ms이며 실제 예약의 입실 준비 완료 시간은 측정하지 않는다. SLOT_LOAD 결과의 queries는 격리된 DB의 performance_schema.events_statements_summary_by_digest에서 대표 SELECT 패턴별 실행 횟수 차이다. 준비 검사 구독(readiness), 중계(relay), 검사(check), 외부 작업(operation), 정기 배치(batch)를 구분하며 실험 시간이 다를 때는 queries_per_s도 비교한다. 영수증 확인용 SQL은 포함하지 않는다.

연속해서 한 슬롯만 활성일 때 나머지는 최대 4주기마다 실행한다. 첫 성공·활성 슬롯 전환·동시 활성·실행 중 작업이 있으면 다음 주기에 완료된 슬롯을 모두 실행한다. 로컬 86e0e36과 #456~#463·#474 통합 후보에서 각각 60건 처리에 7.351초와 7.494초, 이벤트 p95는 129.3ms와 134.2ms였다. 대표 SQL 횟수는 준비 검사 구독 120→120, 중계 144→54, 검사 120→30, 외부 작업 119→30, 정기 배치 15→4였다. 통합 수치에는 다른 변경 효과도 포함된다.

슬롯별로 독립 대기만 적용한 초기 후보는 #454 부하의 예약 1천 건에서 이벤트 완료 중앙값이 625ms에서 1945ms로 늘었다. 연계 작업 재개 후 730ms로 줄었다. 통합 후보의 1천·1만·10만 건 비교에서 완료 시간을 포함한 기존 회귀 기준을 통과했다.

SC-57 → AC-57 → [TaskLifecycleTests](kotlin/TaskLifecycleTests.kt)의 `namedWorkersLeaveMvcAvailableAndStopWithContext`를 JDK 21과 Docker에서 `cd backend && ./gradlew test --tests stayready.TaskLifecycleTests`로 실행한다. 두 실행 계약에 지연 작업을 제출하고 이름과 가상 스레드 여부, MVC 기본 실행기, U04 준비 완료, 종료 후 중단과 추가 제출 거부를 확인한다. 실제 업무 작업과 정비 알림 중복 방지는 백엔드 회귀 검사에서 확인한다.

## 내부 Outbox 격리와 복구 (#261)

JDK 21과 Docker 환경에서 `cd backend && ./gradlew test --tests stayready.OutboxRecoveryTests`로 [MySQL 인수 테스트](kotlin/OutboxRecoveryTests.kt)를 실행한다.

- SC-51 → AC-51 → `conflictDoesNotBlockLaterEvent`에서 충돌 원본 보존과 후속 전달 1건, 충돌 재처리 거부를 확인한다.
- SC-52 → AC-52 → `rollbackBackoffAndManualRecovery`에서 수신 롤백, 1초·3초 경계, 3회 격리와 수동 재처리 성공 1회를 확인한다.

## 운영 API 경계 사전 검증 (#283)

SC-01·11·30 · AC-01·11·30 및 SC-03 · AC-03의 test_error_category는 403·404·409·503·연결 단절·형식 오류를 구별한다. test_server_only는 가상 자격 표식이 번들·오류·로그·저장소·직렬화 속성에 남는지 검사한다.

`python -B -m pytest tests/operator_ui/test_api_boundary.py -q`는 정상 11건 통과, 같은 명령 앞에 `SR_SAMPLE=invalid`를 붙이면 위반 11건 실패를 기대한다. 정적 관측 예시로 단언만 검증하며 실제 MSW·빌드 산출물 검사는 구현 후 별도로 실행한다.

## Compose 모의 사건 인수 테스트 (#329)

[사건 생성·재현 계약](../docs/design.md)과 [사용자 시나리오](../docs/scenarios.md)를 기준으로 한다. [E2E 환경](e2e/README.md)의 Python 의존성과 Docker Compose v2.24.4 이상을 준비한다. 저장소 루트에서 서비스 목록을 확인한 뒤 테스트를 수집하고 실행한다. --collect-only는 수집만 수행한다.

```sh
docker compose config --services
python -B -m pytest tests/compose_simulation.py -q --collect-only
python -B -m pytest tests/compose_simulation.py -q --tb=short
```

[시뮬레이션 검사](compose_simulation.py)는 별도 프로젝트에 테스트용 구성 파일을 추가해 실행한다. 기본 구성에 생성기가 없으며 시뮬레이션에서만 seed와 event-generator가 추가되는지 확인한다.

- SC-02·06·39·40·41의 공통 전제인 격리는 시뮬레이션별 내부 서비스의 호스트 포트 및 호스트 네트워크 사용 여부로 확인한다. 재현 검사는 독립 프로젝트 두 개를 차례로 기동하고 각각 종료하며 해당 프로젝트의 테스트 볼륨만 제거한다. 외부 볼륨과 쓰기 가능한 호스트 마운트는 거부한다.
- 재현 표본은 동일 체크아웃, 기본 시드 데이터 버전, SIM_SEED=tc329, 2026-12-16 15시 30분 서울 시각, 1초 간격, 상한 3건, 외부 입력 없음으로 고정한다. 기동 제한은 600초, 계획 관측은 실행당 90초, 정리는 90초다. read_plan은 생성기 로그에서 kind가 plan인 JSON 행의 sequence 1~3을 키로 scheduledAt, eventType, target, sourceVersion을 비교한다. 이는 테스트 입력 형식이며 생성기의 실제 로그 형식 확정 시 변환은 read_plan에서 담당한다. 웹훅 도착 순서는 생성 계획 순서로 사용하지 않는다.

기존 127.0.0.1 환경에서 [HTTP와 MySQL 검사](e2e/test_webhooks.py)를 별도 실행한다. JDK 21을 사용하며 HTTP 요청은 8초, env.until의 각 관찰은 기본 15초로 제한한다. 이 결과만으로 Compose 연동이 완료되지는 않는다.

```sh
bash tools/e2e/run.sh -k 'test_fault_revokes_old_grant_while_operator_withholds_approval or test_sender_retries_original_outbox_event or test_cancellation_and_late_reservation_update or test_independent_fanout_after_subscriber_interruption or test_event_id_scoped_to_producer or test_rejected_delivery_then_recovery or test_rolled_back_source_change_never_delivered'
```

| 시나리오·인수 조건 | 관측 기준 |
|---|---|
| SC-02·AC-02 | 승인 전 신규 배정·안내 0건, 승인 후 U04와 DB 모두 1205호 준비 완료, 새 권한과 발송 성공 각각 1건 |
| SC-06·AC-06 | 취소 뒤 과거 배정 재생에도 추가 배정과 안내 0건 |
| SC-39·AC-39 | 원본 롤백 시 미전달, 응답 유실은 같은 Outbox ID·본문으로 재시도하고 원본 버전·권한 ID를 대조한다. 접수와 실제 회수는 각각 1건 |
| SC-40·AC-40 | 같은 ID를 발신자별로 분리하고 중단 후 누락된 구독자만 복구한다 |
| SC-41·AC-41 | 접수 거절 뒤 복구와 429의 Retry-After를 대조한다. 대기 9초에는 재전송하지 않고 10초에 같은 웹훅을 전달한다 |

### 비동기 처리 현황 (#265)

저장소 루트에서 MySQL 클라이언트로 가상 DB에 접속한 뒤 `source backend/src/main/resources/workflow-metrics.sql`로 현황을 읽는다. 기본 기준은 조회 시점의 UTC다. 고정 시계의 경우 같은 세션에서 `SET @observed_at = '2026-12-16 06:30:00';`으로 가상 UTC를 지정하고 확인 후 `SET @observed_at = NULL;`로 되돌린다. outbox/all은 내부 발신 합계이고 inbox의 readiness와 room-change는 각 구독자의 현황이다.

REQ-08 · SC-40·41 · TC-40·41의 추가 검사다. JDK 21과 Docker에서 `cd backend && ./gradlew test --tests stayready.InboxRecoveryTests.metricsTrackUnresolvedWork`로 실행한다. [MySQL 검사](kotlin/InboxRecoveryTests.kt)는 가상 UTC 시각에 내부 발신 2건과 외부 수신 1건을 사용한다. 내부 발신 미전달 및 구독자별 미처리 수에는 격리도 포함한다. 가장 오래 기다린 초, 미해결 실패 시도 합, 재시도 대상과 격리 건수를 구별하고 복구 후 0을 확인한다. 누적 이력은 측정하지 않는다. 작업과 구독자 외 태그나 본문이 출력되면 실패한다.

### PMS 모의 원본 제어 (#333)

Docker와 E2E Python 의존성을 준비하고 루트에서 `python -B -m pytest -p no:cacheprovider tests/sim_events.py -q`를 실행한다. 격리된 MySQL과 루프백 HTTP를 사용하며 웹훅 전송 응답만 503, 202 순서로 대체한다.

- SC-39·40 / AC-39·40에서 예약 수정·취소·배정 각각의 원본 재조회와 Outbox 버전을 대조한다. 동일 버전 경합은 한 번만 커밋되고, 저장 실패 시 원본과 Outbox 모두 그대로다. 재전송 ID와 본문은 동일하다.
- SC-06·46 / AC-06·46에서 취소 후 최신 버전으로 다시 요청해도 신규 배정·권한·안내가 생기지 않는지 확인한다. 서버 구독자와 늦은 검사 완료의 처리는 이 모의 원본 검사 범위에서 제외한다.

### 독립 조회 병렬 실행 (#271)

JDK 21과 Docker에서 `cd backend && ./gradlew test --tests stayready.IoBoundaryTests --tests stayready.CheckExecutorTests.rechecksUsingLiveSourcesAndCommitsOnlyLatestResults`를 실행한다. SC-01·AC-01 정상 A에 대해 [overlapAndCancelIndependentReads](kotlin/IoBoundaryTests.kt)는 각 180ms 지연을 준 세 조회가 동시에 실행되고 순차 지연 합계 540ms보다 빨리 끝나는지 확인한다. PMS에 600ms 지연을 먼저 주고 출입 조회를 3초 보류해 기존 1초 제한이 PMS부터 적용되는지 검사한다. DB 저장과 실행 오차를 450ms 허용하며 출입 취소와 활성 작업 반환도 확인한다. 정비 누락은 미준비, 과거 예약 버전은 후속 조회 없이 미준비여야 한다. SC-42·46의 검사 세대 경합·취소 회귀는 두 번째 테스트에서 확인한다.

### 운영 화면 성능 및 요청 수 (#301)

SC-01·AC-01과 SC-11·AC-11의 조회 경로에 대한 추가 성능 검사다. Node.js 24와 Google Chrome을 준비한 뒤 `cd frontend && npm ci && npm run build && node ../tests/dashboard-performance.mjs`를 실행한다. 127.0.0.1의 3391 포트에서 Next.js를 실행하고 임의 포트에 연결한 가상 API로 두 지점과 예약 201건을 제공한다. `--requests`를 추가하면 Lighthouse를 생략한다.

가 지점에서 첫 100건과 더 보기 100건을 표시하고 지점 선택을 거쳐 나 지점 1건으로 전환한다. 각 단계에서 Playwright 조작과 표시 대기를 합친 경과 시간(ms)과 서버 프록시를 통과한 API 요청 수를 기록하고 경로는 단언으로 검증한다. 각 지점 전환에서 지점 확인·요약·첫 페이지를 한 번씩, 더 보기에서 추가 페이지를 한 번 요청해야 한다. 표시 후 11초간 5초 폴링 두 회를 관찰한다. 로컬 부하로 한 주기가 5.5초 이상 걸리면 요청 수가 적을 수 있으므로 로그와 함께 확인한다.

수정 전 e837326 기준 macOS arm64, Chrome 159, 각 1회 측정했다. 홈 543ms, 가 100건 409ms, 200건까지 추가 123ms, 복귀 328ms, 나 1건 119ms였다. 가와 나 진입 모두 5건으로 요약과 첫 페이지가 두 번 요청됐다. 11초간 가 6건과 나 4건의 폴링은 예상과 일치했다.

Lighthouse 모바일 기본 설정으로 성능·접근성을 측정한다. 순서대로 80점·90점 미만이면 경고하는 기존 기준을 적용한다. 출력은 0~1의 점수와 LCP(ms)다. 수정 전 홈은 98점·100점과 1,241ms, 가의 첫 100건은 83점·100점과 3,502ms로 두 화면 모두 기준 이상이었다. Lighthouse의 별도 탐색은 전환 요청 수 단언에 포함하지 않는다. 실제 백엔드 지연과 운영 환경 분포는 측정하지 않았다.



수정 후 같은 환경에서 홈 293ms, 가 100건 123ms, 추가 100건 73ms, 복귀 232ms, 나 85ms였다. 진입마다 5건에서 3건으로 줄었고 추가 조회 1건과 11초 폴링 6건·4건은 유지됐다. 재측정한 홈 성능·접근성은 97·100점(LCP 1,218ms), 목록은 87·100점(3,026ms)이었다. 동시 빌드 중 첫 측정은 홈 60·100점, 목록 88·100점이었고 별도 npm run lighthouse 홈도 74·100점으로 경고 기준에 걸렸다. 부하와 측정 시점에 따라 달라지는 점수로 지속적인 성능 개선을 단정할 수 없다. npm run typecheck와 npm test 88건, 프로덕션 빌드가 통과했다.

검사 로그를 요청 건수만 출력하도록 바꾼 후 같은 단언이 통과했다. 홈과 목록 성능은 각각 99점과 94점, 접근성은 모두 100점이었다.

### 프로세스별 시크릿 조회 (#384)

SC-11·36·41 / AC-11·36·41에서 `python -B -m pytest tests/secret_startup.py -k health_probe -q`로 LocalStack 준비 확인 경로를 검증한다. Docker에서 `RUN_LOCAL_SECRETS=1 python -B -m pytest tests/secret_startup.py -k once_per_process -q`로 격리 프로젝트를 기동한다. 초기화의 기존 값 조회와 생성은 별도로 집계하며 서버 최초 기동과 재시작마다 조회가 각각 1회여야 한다. 각 기동 후 유휴 60초와 인증된 지점 조회 60초 동안 추가 호출이 없어야 한다. 실행에는 최소 4분이 걸린다.

### 로컬 시크릿 기동 (#345·#428)

- SC-11·36·41 / AC-11·36·41의 공통 기동 설정은 `python -B -m pytest tests/secret_startup.py -q`로 확인한다. 기본 실행은 단일 LocalStack 구성과 읽기 전용 훅, 서버와 모의 서비스의 의존 조건 및 상태 검사를 확인하고 실제 기동 3건을 건너뛴다.
- #394 SC-11 / AC-11은 `RUN_LOCAL_SECRETS=1 python -B -m pytest tests/secret_startup.py -k boot_rotation_and_fail_closed -q`로 확인한다. #428부터 LocalStack만 재시작하면 내부 훅이 가상 시크릿을 복원한다. 기존 서버는 추가 조회 없이 지점을 반환한다. 서버를 다시 시작한 뒤 조회 1회와 지점 응답, 기존 DB 표본 보존을 검증한다.
- #428 SC-11·36·41 / AC-11·36·41은 `RUN_LOCAL_SECRETS=1 python -B -m pytest tests/secret_startup.py -k failed_hook -q`로 검사한다. 잘못된 모의 토큰 JSON으로 훅이 실패하면 준비 단계가 완료돼도 LocalStack은 unhealthy이고 서버와 모의 서비스는 시작되지 않아야 한다.
- Docker 빌드가 가능한 환경에서는 `RUN_LOCAL_SECRETS=1 python -B -m pytest tests/secret_startup.py -q`로 격리 프로젝트를 실행한다. 임시 볼륨에 넣은 표본 유지, Next.js 지점 조회, 무인증 거부, LocalStack 조회 횟수, 재시작 후 토큰 교체와 기동 오류를 확인한다. 접근 거부는 같은 내부 주소에서 가짜 403 서버로 재현한다. 종료 시 해당 프로젝트와 볼륨을 제거한다. 실제 AWS 자격은 사용하지 않는다.
- 지점 제한 계정과 웹훅 발신자 회귀는 `bash tools/e2e/run.sh -k 'test_u01_properties or test_webhook_validation'`로 별도 확인한다.

### 서버 종료와 재시작 복구 #270

SC-60·AC-60·TC-60 모의 출입 서비스 검사는 Docker와 E2E 의존성이 있는 환경에서 `python -B -m pytest -q tests/e2e/test_access_reissue.py`로 실행한다. 동일 배정의 권한 회수 후 동시 재발급, 과거 키 재전송, 재회수 후 새 권한 발급과 회수 이력 보존을 확인한다.

SC-05·AC-05의 추가 검사다. JDK 21과 Docker에서 `cd backend && ./gradlew test --tests stayready.ShutdownTests`를 실행한다. 가상 작업 2개 중 하나는 종료 신호 후 250ms에 신규 인계 거부와 HTTP·DB 자원 생존을 확인하고 다른 하나는 WORKFLOW_SHUTDOWN_GRACE_MS=750 이후 인터럽트를 관찰한다. 측정값은 Gradle 테스트 XML의 shutdown interrupt ms에 남는다.

루트에서 `bash tools/e2e/run.sh -k sigterm_after_notice_acceptance`로 모의 안내 서비스가 1205호 안내를 접수하고 응답만 보류한 동안 JVM에 SIGTERM을 보낸다. 같은 MySQL과 모의 서비스를 유지하고 JVM만 재시작해 이력 GET 우선, PUT 1회, 변경 안내 1건, 객실 변경 완료 및 미전달·격리 내부 이벤트 0건을 검사한다. SC-06·40·44 회귀는 기존 TC-06·40·44를 함께 실행한다.

### 워크플로 부하와 배치 간섭 (#263)

WORKFLOW_RELAY_SLOTS, WORKFLOW_CHECK_SLOTS, WORKFLOW_OPERATION_SLOTS는 각각 릴레이, 입실 검사, 명령 실행의 동시 작업 수다. 각 값은 1~8이며 기본값은 2다. 릴레이 슬롯은 한 번에 최대 4건을 순차 처리한다. 배치와 워크플로에는 별도 타이머를 사용한다.

REQ-08과 SC-40·41의 추가 동시성 회귀다. Java 21과 Docker에서 아래 명령으로 [워크플로 부하](kotlin/WorkflowLoadTests.kt), 최신 세대 반영과 취소 후 구버전 거부를 함께 실행한다.

```sh
cd backend
RUN_WORKFLOW_LOAD=1 RELAY_CAP=2 ./gradlew test --rerun \
  --tests stayready.WorkflowLoadTests \
  --tests stayready.CheckStoreTests.guardsLatestGenerationAndEffects \
  --tests stayready.ReadinessCaseTests.tc29CancellationRejectsOlderVersionsAndClosesBothKinds
grep 'relay/s=' build/test-results/test/TEST-stayready.WorkflowLoadTests.xml
```

RUN_WORKFLOW_LOAD를 생략하면 장시간 부하만 건너뛴다. RELAY_CAP은 검사할 릴레이 동시 실행 상한으로 구현 전에는 1이다. 동일 시각 MySQL Outbox 1,000건을 준비하고 Spring 스케줄러 시작부터 완료까지 초당 처리량과 각 성공한 릴레이 호출 시작까지 대기시간의 950번째 값(ms)을 측정한다. dbPeak는 2ms 간격으로 표본을 수집한 Hikari 활성 연결 최댓값이며 순간 최댓값보다 작을 수 있다. 다른 작업은 모의 처리한다. 건별 1회 전달과 버전 보존, 종료 후 잔여 작업 및 연결 0건을 확인한다. 별도 배치 지연 검사에서는 배치를 막아 둔 2초 동안 릴레이가 3번 이상 진행해야 한다.

### 서버 설정 검증 (#347)

SC-11·36·41 / AC-11·36·41의 공통 기동 조건을 `cd backend && ./gradlew test --tests stayready.StartupSettingsTests`로 검사한다. MockEnvironment와 모의 시크릿 조회기를 사용해 업무·Compose·루프백 설정, 필수 키, 경계값, 모드 충돌, URL과 시각, 오류 키 일괄 보고 및 예외 내 민감값 비노출을 확인한다. 일반 설정 오류와 명시적 E2E는 원격 조회 0회, 정상 업무 기동과 조회 후 토큰 오류는 1회다. 실제 프로세스의 기동·로그와 인증 회귀는 위 #345 절차로 별도 확인한다.

### Compose 모의 발신자 지점 범위 (#359)

SC-36·39·40 및 AC-36·39·40의 [웹훅 접근 검사](kotlin/ComposeWebhookScopeTests.kt)는 Java 21에서 `cd backend && ./gradlew test --tests stayready.ComposeWebhookScopeTests`로 실행한다. 지점 세 곳을 설정한 Compose에서 모의 발신자 네 역할의 범위와 p2·p3 예약 변경 본문 수락을 확인한다. p4, 발신자 불일치, 제한 운영 계정의 p2 접근과 일반 모드 발신자의 p2 요청은 403이어야 한다.

### Compose 기동 범위 (#332)

Compose integration의 startup 작업은 시크릿 및 브라우저 검사와 병렬로 이 파일 전체를 실행한다. 기본·단일·반복 기동 3건, 테스트 구성 3건, 오류 차단 5건, 가상 자정과 웹훅·격리 3건을 JUnit 이름으로 대조한다. 필수 사례의 누락과 건너뜀은 실패다.

Python 3.11 이상과 pytest, Docker Compose v2.24.4 이상이 필요하다. 루트에서 `python -B -m pytest tests/compose_startup.py -q`로 SC-01·11의 단일 예제 구성과 SC-13·14·39의 테스트 전용 설정, 포트 격리와 생성기 의존 조건을 검사한다. 기존 COMPOSE_PROFILES와 --profile 지정에도 일반 실행의 서비스 목록은 같다.

`RUN_SIM_STARTUP=1 python -B -m pytest tests/compose_startup.py -q`로 실제 기동을 검사한다. test_repeat_default는 새 프로젝트에서 예제 예약의 버전을 바꾸고 두 차례 종료·재기동한다. 종료 후 네트워크와 컨테이너가 남지 않고 재기동 시 상시 서비스 5개가 새 네트워크에 연결되며 예제 5건과 수정한 버전이 유지돼야 한다. 시뮬레이션은 별도 프로젝트에 `-f compose.yaml -f tests/compose.simulation.yaml`과 SIM_MODE를 적용한다. 잘못된 설정 5건은 DB 기동 전에 거부한다. 종료 후 테스트 프로젝트의 볼륨만 제거한다.

- SC-13 / AC-13에서 서울 23시 58분부터 가상 자정까지 U02의 날짜, 당일 예약 2건에서 0건으로 전환, 기본 DB 표식 보존을 확인한다.
- SC-14 / AC-14에서 내부 정비 제어 요청 후 25초 이내에 긴급 1건을 확인한다.
- SC-39 / AC-39에서 전달 성공 후 동일 Outbox의 미전달 상태와 재시도 시각을 복원해 발신 2회, 수신 1건과 구독자 처리 시각 불변을 확인한다. 실제 202 유실은 #329의 HTTP 재전송 검사에서 별도로 확인한다.

### 가상 스레드 HTTP·검사 적체 부하 (#273)

SC-01~07·AC-01~07의 조회, 장애 복구와 동일 승인 경합 경로를 [가상 스레드 부하 검사](e2e/test_virtual_load.py)로 확인한다. JDK 21의 java, jcmd, jfr와 pgrep, Python, Docker가 필요하다. 로컬 가상 서비스와 일회용 MySQL만 사용한다.

```sh
RUN_VIRTUAL_LOAD=1 LOAD_COUNT=64 PMS_COUNT=8 bash tools/e2e/run.sh -s -k 'virtual_load or approval_load'
(cd backend && RUN_WORKFLOW_LOAD=1 RELAY_CAP=2 ./gradlew test --rerun --tests stayready.WorkflowLoadTests --tests stayready.PoolRecoveryTests --tests stayready.InboxRecoveryTests)
```

HTTP 호출자 최대 8개, 앱 힙 384MiB, Hikari 풀 2개를 사용한다. 1,000건 이벤트 릴레이는 #263의 별도 검사다. 가상 예약 A 하나를 공유하는 HTTP 검사에서는 목록을 8회 예열하고 정상·DB 포화·재시작 직후 각각 64건을 한 차례 실행한다. DB 포화는 arrival, PMS 지연은 모의 서비스의 mock_reservation 쓰기 잠금을 잡고 다른 세션 대기를 확인한 뒤 250ms 더 유지한다. PMS는 수동 재검사 접수부터 최종 판정 및 앞 세대 대체까지 관찰한다. 별도 환경에서 동일 제안을 동시에 승인해 201 응답과 승인 원장, 신규 안내가 하나씩이고 최종 배정 버전이 8인지 검사한다.

재시작은 이전 JVM 종료 후 같은 DB에 미처리 검사 16세대를 넣어 기동한다. 포트 준비까지 걸린 시간과 워커 활성화 후 대기열이 비는 시간을 구분한다. 대체된 세대를 포함한 16건을 대조하고 최신 검사 결과와 예약·배정 버전, 변경 안내 0건을 검증한다. 외부 접수 직후 SIGTERM과 이력 조회는 #270, 역순·유실 및 미해결 건수는 #265의 지표 검사와 TC-40·42·44를 함께 확인한다.

출력은 표본 수, 초당 처리량, 개별 HTTP 응답 p95·p99(ms, 올림 순위), 오류 건수(8초 초과 포함), 잠금 해제 후 완료 시간(ms, 잠금 없는 경우 제출 직후부터), JFR 핀 건수와 연결 획득 대기 표본 수·합계(ms) 순서다. PMS 처리량과 완료 시간에는 비동기 검사 종료 확인도 포함한다. JFR은 JVM별로 jdk.VirtualThreadPinned 0ms 이상과 jdk.ThreadPark 1ms 이상을 기록한다. 최대 48프레임에 HikariPool과 getConnection이 함께 나타난 park만 합산하므로 풀의 전체 대기 시간은 측정하지 않는다. 핀이 있으면 첫 스택을 출력한다. 원본은 pytest 임시 경로에만 저장한다.

#270 병합 전 47d2b2f 기준 측정(arm64 macOS, Java 21.0.13.1, MySQL 26.10.0.1, Docker 메모리 약 3.9GiB, 다른 빌드와 자원 공유)에서 아래 결과를 얻었다. 전체 208건 중 HTTP 오류 0건이다.

| 구분 | n | 건/초 | p95·p99 ms | 완료 ms | 핀 | 연결 대기 표본·합계 ms |
|---|---:|---:|---:|---:|---:|---:|
| 정상 | 64 | 180.13 | 63.5·79.4 | 330 | 0 | 1·28.2 |
| DB 포화 | 64 | 83.58 | 472.3·499.7 | 355 | 0 | 1·237.8 |
| PMS 지연 | 8 | 3.02 | 410.4·410.4 | 1306 | 1 | 3·108.1 |
| 재시작 후 | 64 | 52.43 | 548.1·554.6 | 1204 | 18 | 2·642.8 |
| 승인 경합 | 8 | 40.15 | 195.6·195.6 | 187 | 7 | 1·67.0 |

기동 8,985ms, 별도 적체 해소 2,458ms였다. PMS·재시작·경합 첫 핀은 VirtualThread.parkOnCarrierThread에서 ReentrantLock 및 Kotlin reflection DefaultSimpleLock.lock으로 이어졌다. 8건 표본은 두 분위수 모두 최대값이다. 초기 탐색에서는 PMS 8건 중 HTTP 제한 8초 초과가 한 번 발생했고 잠금 대기를 확인하고 지연을 적용한 본 측정에서는 재현되지 않았다. 환경 부하에 따라 변동하므로 한 번의 측정으로 성능 향상을 단정하지 않는다.

오류·중복·유실·과거 세대의 판정 덮어쓰기는 한 건이라도 실패다. 같은 환경에서 한 시나리오의 p95가 기준 두 배를 넘거나 처리량이 절반 미만이면 재측정한다. 이 경고 폭은 초기 예열 후 정상 조회 탐색치 324.84건/초와 본 측정 180.13건/초 사이의 약 1.8배 편차를 반영했다. 동일 조건 3회 중앙값도 경고 범위이면 연결 대기와 핀 스택을 우선 대조한다. 배포 환경의 목표 수치로 사용하지 않는다.

같은 코드에서 #263 릴레이 1,000건은 초당 36.84건, 대기 p95 25,754ms, 풀 및 릴레이 동시 최대 2였다. WorkflowLoadTests·PoolRecoveryTests·InboxRecoveryTests 8건이 통과했다. 이 검사는 가상 예약 16세대의 적체 측정과 분리해 실행했다.

같은 조건으로 #270 후보 30ce748의 backend를 적용해 한 차례 다시 측정했다. HTTP 오류는 208건 중 0건이었다.

| 구분 | n | 건/초 | p95·p99 ms | 완료 ms | 핀 | 연결 대기 표본·합계 ms |
|---|---:|---:|---:|---:|---:|---:|
| 정상 | 64 | 370.71 | 29.2·36.7 | 167 | 0 | 0·0 |
| DB 포화 | 64 | 185.86 | 272.2·280.0 | 83 | 0 | 1·14.0 |
| PMS 지연 | 8 | 7.87 | 85.2·85.2 | 435 | 15 | 1·22.2 |
| 재시작 후 | 64 | 157.04 | 273.5·279.8 | 399 | 14 | 1·4.6 |
| 승인 경합 | 8 | 22.11 | 350.7·350.7 | 344 | 5 | 1·42.2 |

기동 2,746ms, 적체 해소 1,274ms였다. 검사 16건을 모두 확인했고 최종 세대가 준비 완료로 남았다. 승인 8건 경합 후 1205호 변경 안내는 1건이었다. 승인 경합의 처리량은 기존의 55%, p95는 1.79배로 악화됐지만 두 경고 기준에 이르지는 않았다. 나머지 네 조건에서는 처리량이 늘고 p95가 줄었다. PMS 핀이 1건에서 15건으로 늘었으며 세 조건 모두 첫 핀 스택에서 Kotlin reflection의 동일한 잠금 경로를 확인했다. 공유 환경의 부하를 일정하게 유지하지 못했으므로 관측 차이를 종료 정책 변경의 효과로 확정할 수 없다.

후보 적용 후 워커·풀·수신 복구 8건도 통과했다. 릴레이 1,000건은 초당 41.96건, 대기 p95 22,576ms, 풀 및 릴레이 동시 최대 2였다.

### 서버 유휴 쿼리 (#441)

SC/AC-01·11·36·41은 `RUN_IDLE_DB=1 python -B -m pytest -qs tests/idle_backend.py`로 확인한다. 별도 프로젝트에서 단계마다 6초 안정화 후 10초간 MySQL 전역 카운터를 측정한다. 구간 양끝에서 미전달 이벤트가 0건인지 확인한다. 모의 서비스만 기동한 구간 대비 서버 추가 후 초당 SELECT 증가량이 80회 미만이어야 한다. 측정값은 전체 DB의 구간 차이이며 개별 처리기 호출 수는 별도 검사한다.

### 웹훅 적체와 재시작 (#264)

REQ-08 · SC-40·41 · TC-40·41의 추가 회귀 검사다. Java 21과 Docker에서 `cd backend && ./gradlew test --tests stayready.WebhookBatchTests --rerun-tasks`로 실행한다. 별도 Testcontainers MySQL에 동일 시각 가상 이벤트 1,000건을 넣고 앞 200건의 원본을 조회 불가로 설정한다. 첫 정상 건 0201까지 대기 목록 SELECT 횟수와 JDBC 반환 행 합계·최댓값을 `build/test-results/test/TEST-stayready.WebhookBatchTests.xml`의 pending queries에서 확인한다. 물리 스캔 행은 측정하지 않는다. 이 표본에서는 배치당 최대 200행과 전체 1,000행 미만 반환을 검사한다. 이후 0205 이후 건의 수신 확인을 미리 채우고 두 소비자와 새로 구성한 작업자가 0201~0204를 각각 한 번만 반영하는지 확인한다.

### 사건 추적과 실행 요약 (#338)

루트에서 `python -B -m pytest tests/simulation_trace.py -q`로 SC-39·40·41과 AC-39·40·41의 실행 설정, 발신자가 다른 동일 이벤트 ID, 전달 시도와 수신·구독 효과, 실패와 대기, 버전 불일치 거부 및 민감값 제외를 검사한다. 재전송 시도는 각각 세고 수신은 발신자와 이벤트 ID별로, 처리는 구독자별로 센다. 실패는 원본 변경을 확인하지 못한 요청이며 대기는 아직 수신되지 않은 원본이다.

`RUN_SIM_TRACE=1 python -B -m pytest tests/simulation_trace.py -q`는 Docker Compose에서 tc329 시드로 별도 프로젝트를 기동한다. 원본 커밋 3건과 구독 처리를 기다려 생성 로그를 simulator.trace에 전달하고 Outbox 시도, Inbox 수신, 구독자 확인, 초기 표본을 제외한 발송 성공 안내 건수를 MySQL에서 독립적으로 검산한다. 종료 시 이 프로젝트의 볼륨만 제거한다.

### 무작위 사건 계획과 제한 (#334)

루트에서 Python 3.11 이상과 pytest로 `python -B -m pytest tests/random_generation.py -q`를 실행한다. SC-02·AC-02의 자동 승인 금지와 단일 가중치, SC-06·AC-06의 취소 후 변경 금지, SC-08·AC-08의 기간 중복 시 대기, SC-39·AC-39의 적체·유실 시 전송량 제한 및 종료를 가상 단조 시계와 모의 제어 기록으로 검사한다. 실제 원본과 전달 효과는 별도 HTTP 검증 대상이다. 격리한 두 실행의 동일 계획 비교는 Docker Compose에서 `python -B -m pytest tests/compose_simulation.py -k replay_same_inputs -q`로 확인한다.

### 모의 원본의 재확인 시각 (#369)

SC-02·15 / AC-02·15에서 가상 시계로 PMS와 정비 원본을 두 번 읽는다. Compose에서는 4분이 지난 후에도 성공한 재조회 시각을 사용하고 원본 버전과 검수 미완료 상태를 유지한다. 고정 시계에서는 명시된 과거 관측을 보존한다. 저장소 루트에서 E2E 의존성을 설치한 뒤 `python -B -m pytest tests/source_observation.py -q`로 실행한다.

### 모의 서비스 유휴 연결 (#440)

SC/AC-11·36·39·41은 `RUN_IDLE_DB=1 python -B -m pytest -qs tests/idle_simulator.py`로 확인한다. 별도 프로젝트에서 단계마다 6초 안정화 후 10초간 MySQL 전역 카운터를 측정한다. 구간 양끝에서 미전달 이벤트가 0건인지 확인한다. 10초 동안 측정과 상태 검사를 포함한 연결 증가량이 60회 미만이어야 한다.

### 생성 제어와 격리 초기화 (#340)

SC-06·AC-06 및 SC-39·AC-39의 추가 검사로 `python -B -m pytest tests/simulation_control.py tests/random_generation.py -q`를 실행한다. 일시정지 전 커밋 기록, 재개 후 순번과 같은 시드의 계획을 대조한다. 초기화는 가상 Docker 명령과 pytest 임시 디렉터리로 범위 오류·소유 불일치·실행 중 거부와 다른 모드 보존을 확인한다. 실제 Compose 신호와 접수 후 전달 추적은 별도 통합 검증 대상이다.

### 장애 주입과 모드 격리 (#337)

루트에서 `python -B -m pytest tests/chaos_injection.py -q`로 [장애 주입 검사](chaos_injection.py)를 실행한다. SC-40·AC-40은 동일 본문·ID의 중복 1회, 지연 30초, 같은 지점·원본의 역순과 후속 버전 부재 시 해제를 가상 시계로 확인한다. SC-03·21·AC-03·21 후보 선점, SC-05·AC-05 응답 유실, SC-38·AC-38 일시·영구 실패는 첫 대상 1회 적용, 동시 요청 경합, 순서와 미주입 기록을 검사한다. 기본·demo·random에서는 장애가 없어야 한다.

업무 효과는 별도로 `bash tools/e2e/run.sh -k 'test_u09_x01_competing_candidates or test_response_lost_after_acceptance or test_notice_rows or test_u06_tc38_operation_status or test_webhook_durable_receipt_replay_and_conflict or test_cancellation_and_late_reservation_update'`로 검증한다. 실제 chaos 프로필의 제어 연결과 주입 결과는 해당 로그와 가상 DB를 대조한다.

## 실제 운영자 승인 통합 검증 (#300)

Docker Compose와 Python 가상 환경에서 저장소 루트 기준으로 실행한다. 브라우저 검사는 임의 프로젝트에서 demo의 simulator와 frontend 및 의존 서비스만 기동하고 종료 시 해당 볼륨을 정리한다. 첫 빌드에 수 분 걸릴 수 있다.

```sh
python -m pip install -r tests/operator_ui/requirements.txt
python -m playwright install chromium --only-shell
python -B -m pytest tests/operator_ui/test_operator.py -q
RUN_OPERATOR_BROWSER=1 python -B -m pytest tests/compose_browser.py -q
bash tools/e2e/run.sh -k 'competing_candidates or confirmation_order_gates or response_lost_after_acceptance or cancel_at_external_command_handoff or u07_replay_after_cancellation or unknown_lookup_failure or u07_x03 or fault_revokes_old'
```

- SC-02·30 / AC-02·30에서 1203호 고장 후 승인 전 회수 1건과 안내 0건, 승인 PUT 201 한 번, 준비 완료와 재검사 POST 201 후 1205호 배정·권한·변경 안내 각각 1건을 대조한다.
- SC-03·06 / AC-03·06에서 다른 예약의 1205호 선점 후 승인 거부, A 취소 후 대상 감소 및 변경 안내 0건을 확인한다.
- 마지막 명령은 JDK 21이 필요하다. SC-04·05 / AC-04·05의 회수와 배정 확인 순서, 외부 접수 후 응답 유실과 동일 명령 재생, SC-06·30의 취소 인계 경계와 재검사 키 복구는 브라우저와 별도로 실제 HTTP 및 DB에서 검사한다.

검토용 화면 자료가 필요하면 브라우저 명령에 `OPERATOR_CAPTURE=/tmp/stayready-browser`를 추가해 PNG와 ARIA를 저장한다.

이번 검증에서 사전 화면 10건, 실제 브라우저 2건, HTTP 회귀 16건을 수집해 모두 통과했다. 첫 실브라우저 재검사 400 오류는 빈 스트림 판정을 수정한 후 201을 확인했다.

### 모드별 모의 원본과 화면 대조 (#339)

Docker Compose, Python 3.12와 Chromium이 필요하다. 새 체크아웃 루트에서 격리된 Python 환경을 사용한다. 기본·demo·random·chaos 순서로 각 실행에 전용 프로젝트의 새 볼륨과 임의의 루프백 포트를 쓰고 종료 후 해당 프로젝트의 볼륨만 제거한다.

```sh
python -m pip install -r tests/operator_ui/requirements.txt -r tests/e2e/requirements.txt
python -m playwright install chromium --only-shell
python -B -m pytest -q tests/sim_network.py simulator/test_planning.py tests/compose_simulation.py -k 'not replay'
RUN_DEFAULT_SEED=1 RUN_PROFILE_CHECK=1 python -B -m pytest -qs tests/profile_check.py
```

- #385 SC-01·11 / AC-01·11은 `test_default_seed`에서 최초 기동 시 p1·p2에 준비 완료와 미준비가 있고 외부 사건이 없으며 변경한 행과 전체 예약이 재기동 후 보존되는지 확인한다. 기본 DB만 검사하려면 `RUN_DEFAULT_SEED=1 python -B -m pytest tests/profile_check.py::test_default_seed -q`를 실행한다.
- `test_seed_date`는 모의 시드 서비스 없이 빈 격리 DB만 기동하고 서울 연말 자정 전후의 시각을 MySQL 세션에 고정한 뒤 예제 SQL을 직접 실행해 입실 일시와 날짜를 비교한다.
- `test_profiles_live`는 기본 화면에서 두 지점을 선택하고 각 지점의 요약·목록·상세를 U01~U04와 DB에 대조한다. SC-02·11 / AC-02·11에서 demo의 정비 고장, 생성기 재시작 후 추가 사건 없음, 승인 전후 안내와 회수, 준비 완료 화면을 비교한다.
- SC-06·39·40 / AC-06·39·40에서 tc332 시드와 2초 간격으로 취소 2건만 만든다. random과 chaos의 순번·대상·계획 시각을 비교하고 chaos에서 중복 확률을 1로 지정해 수신과 발송 효과를 대조한다. 지연 확률은 0이다. SC-05 / AC-05의 응답 유실 검사는 #300의 HTTP 회귀 명령으로 분리한다.
- 통신 경계는 서비스 주소 허용 목록, 잘못된 주소 거부와 Compose 공개 포트로 확인한다. 런타임 패킷 추적과 호스트 전체의 네트워크 차단은 측정하지 않는다.

SC/AC-01·02·11·30 (#455)의 기존 볼륨 검사는 `RUN_PROFILE_CHECK=1 python -B -m pytest -q tests/example_upgrade.py`로 실행한다. 임시 프로젝트에서 일부 객실이 있을 때 보존, 성공한 정기 검사만 있을 때 당일 복원, 지난 날짜 보존을 확인한다.

통합 명령에 `PROFILE_CAPTURE=/tmp/sr339-review`를 지정하면 모드별 PNG·ARIA를 남긴다. macOS의 Docker Compose, Chromium에서 실행한 결과는 다음과 같다. 주소·포트·계획 검사는 21건을 통과했다. 별도 무작위 재생 1건은 선택하지 않고 아래 두 모드의 같은 시드로 대조했다.

| 모드 | 원본과 전달 | 운영 화면과 효과 |
| --- | --- | --- |
| 기본 | 모의 서비스에서 10초마다 교대로 외부 이벤트 7종 생성 | 당일 기본 5건과 추가 35건으로 지점별 20건. 기존 볼륨은 [예제 진단](../tools/examples.sql) 참고 |
| demo | 생성기 재시작 후에도 정비 고장 1건, 수신 1건 | 승인 전 신규 안내 0건, 승인 후 1203호 권한 회수와 1205호 안내 성공 1건, 준비 완료 |
| random | A·R001 취소 2건, 전달 시도 2건, 수신 2건 | 입실 대상 0건, 신규 안내 0건 |
| chaos | 같은 순번·대상 및 15시 30분 02초·04초 계획, 전달 시도 4건, 수신 2건 | 입실 대상 0건, 신규 안내 0건 |

demo의 실제 고장 1건은 탐지 후 승인으로 해결했으므로 미탐률과 자동 해결률은 각각 0/1이다. 이 표본과 두 취소 실행에서 초기 안내를 제외한 신규 안내 1건 중 오안내·중복은 각각 0건이다. 취소 모드별 신규 안내 오류율은 분모가 0이므로 산출할 수 없다. 정상 예약 전수 판정, 입실 시각까지의 추적과 수동 확인 대조군이 없어 오탐률·정시 준비 완료율·수동 확인 시간 감소율은 추정하지 않았다.

## 미준비 사유 번역 (#392)

SC-01·02·11·30에서 목록·상세·처리 이력·재검사 실패의 사유와 모바일 가로 넘침을 검사한다. Playwright Python과 Chromium을 설치하고 로컬 프론트엔드를 실행한 뒤 `SR_REASON_URL=http://127.0.0.1:3000 python -B -m pytest -q tests/operator_ui/test_reasons.py`를 실행한다. API는 브라우저에서 가상 응답으로 대체한다.

## TC-19 가상 운영 방식 비교 (#405)

SC-19·AC-19, TC-35·45의 [비교 실험](e2e/experiment_tc19.py)은 저장소 루트에서 JDK 21, Python 3.12 이상, Docker를 사용해 별도 실행한다. 기본 인수 테스트 수집에는 포함되지 않는다.

```sh
bash tools/e2e/run.sh tests/e2e/experiment_tc19.py -k test_tc19 -s
```

[정답표와 실험 조건](../docs/requirements.md#tc-19-운영-방식-비교-실험)에 따라 조건별 유효 예약 100건과 취소 1건을 준비한다. 시간은 2026-12-16 서울 기준이다. 두 방식에 같은 가상 관측을 넣고 실제 서버의 평가 명령을 실행한 뒤 평가자 API U11의 다섯 지표를 MySQL과 독립 기대값에 맞춰 확인한다.

| 표본 | 가상 입력과 기대값 |
|---|---|
| R000 · SC-02 | 고장 후 15:32 승인, 1205호 변경 안내 1건. 운영자 승인 때문에 자동 해결에서 제외한다. |
| R001 · SC-05 | 안내 응답 유실 후 같은 안내 ID로 1305호 관측 2건, 고유 안내 1건. 자동 해결로 기록한다. |
| R002부터 예외 구간 끝까지 · SC-07 | 정비 지연을 감지한다. R002는 16시에도 미준비, 나머지는 15:50 해결이다. |
| 나머지 유효 예약 · SC-01 | 정시 준비 완료, 경고와 변경 안내 없음. |
| R100 · SC-06 | 15:40 취소, 추가 안내와 검토 시간 모두 0, 유효 예약에서 제외한다. |

예외가 아닌 예약을 포함해 R002~R100의 객실 번호는 2000에 예약 번호의 숫자 부분을 더한다. 모든 예약의 입실 예정은 16시다. 검토 시간은 입력 가정이며 예약별 준비 이력과 경고·조치·안내를 고정했다. 이 실험에서 업무 처리기의 고장 복구나 외부 발송을 새로 실행하거나 사람의 작업 시간을 측정하지 않는다. 실제 모의 HTTP 처리와 안내 원장 대조는 별도의 인수 검사에서 확인한다.

| 예외 수 · 건당 검토 | 전수 검토 건수·시간 | 예외 검토 건수·시간 | 시간 감소(분) | 자동 해결 | 미탐 | 오탐 |
|---|---|---|---|---|---|---|
| 5건 · 1분 | 100건·50분 | 5건·5분 | 45/50 (90%) | 3/5 | 0/5 | 0/95 |
| 5건 · 2분 | 100건·50분 | 5건·10분 | 40/50 (80%) | 3/5 | 0/5 | 0/95 |
| 10건 · 1분 | 100건·50분 | 10건·10분 | 40/50 (80%) | 8/10 | 0/10 | 0/90 |
| 10건 · 2분 | 100건·50분 | 10건·20분 | 30/50 (60%) | 8/10 | 0/10 | 0/90 |

전수 검토는 건당 30초, 시간 감소는 0/50이다. 모든 조건의 두 방식에서 정시 준비는 99/100이며 시간 이외 지표는 동일하다. 원본의 오안내와 고유 ID 기준 중복 발송은 각각 0건이다. 검산용 사본에서는 R000의 15:45 안내를 1205호에서 1203호로 바꾸고 R002의 15:30 지연에 대한 감지 기록을 제거한다. U11이 오안내 1건과 미탐 1건을 각각 해당 예약·시각·기대값·관측값과 함께 반환해야 한다.

## 권한 스냅샷 재시작과 동시 조회 검증 (#420)

`cd backend && RUN_GRANT_SCAN=1 ./gradlew test --rerun --tests stayready.GrantScanLoadTests --info`는 MySQL의 승인 후 후보 1천 건 중 마지막 후보만 진행 가능하게 한다. 첫 실행의 반환 행은 잠금 후 재확인을 포함해 1,001,000→32행, 출입 조회는 1,000→16회였다. 마지막 건까지는 총 1,001,000→2,000행과 출입 조회 각각 1천 회였다. 주기 사이 대기를 제외한 연속 실행은 10,413→1,442ms였다. 63주기에 걸친 실제 운영 지연에는 아래 대기 비용이 추가된다.

SC/AC-02·04·06 (#459)에서 진행되지 않는 예약 1천 건의 권한 조회가 단일 실행에 집중되는지 JDK 21로 `cd backend && ./gradlew test --tests stayready.GrantScanTests`를 실행해 확인한다. 전부 진행 불가인 확정 후보 1천 건에서 첫 실행의 모의 출입 호출은 1천 회에서 16회로 줄었다. 두 단계 전체 후보를 읽는 SQL 2회는 단계별 16건 한도의 SQL 2회가 된다. 마지막 후보까지 1회에서 63회로 늘어 유휴 주기 480ms를 가정하면 대기만 약 29.8초가 더 걸릴 수 있다. 실제 호출 시간은 별도다. 변경 ID를 지정한 검사는 순회를 기다리지 않는다. 회수와 발급 순서 및 장애 복구는 tests/e2e/test_grant_snapshot_recovery.py와 test_webhooks.py로 검증한다.

SC-37·43의 [실제 권한 조회 검사](e2e/test_grant_snapshot_recovery.py)는 후속 페이지에 409와 503을 각각 주입한다. 재조회가 보류되는 동안 신규 권한·안내 작업이 없어야 한다. 요청 기록은 병행 조회가 섞일 수 있어 실패한 커서의 발급 페이지를 찾고, 첫 회수 요청이 기록되기 전까지 새 스냅샷별로 검사한다. 첫 페이지부터 마지막까지 같은 스냅샷에서 커서가 이어지며 세 번째 페이지에서 활성 권한이 확인돼야 통과한다. 기존 권한 회수 후에는 1205호 권한과 안내가 각각 한 건이어야 한다.

저장소 루트에서 다음 두 검사를 실행한다. 합성 검사는 tests/e2e/requirements.txt 설치 후 실행하며 기본 HTTP 검사 수집과 분리한다. 서로 다른 목록을 합치거나 마지막 페이지가 빠진 경우, 커서가 끊기거나 회수 이후에만 완성된 경우를 거부한다.

```sh
python -B -m pytest -q tests/e2e/check_grant_chain.py
bash tools/e2e/run.sh -k test_restart_incomplete_grant_scan
```

## 지점 잠금 경합 대조 (#458)

SC/AC-02~06에서 지점별 시간대 조회와 예약별 잠금을 함께 사용할 때의 대기 시간을 `python -B -m pytest -qs tests/property_contention.py`로 비교한다. 격리한 MySQL에서 이벤트·배치의 실제 시간대 SQL과 첫 예약의 행 잠금을 5초간 유지하고 동일 예약, 같은 지점 다른 예약, 다른 지점의 세 트랜잭션을 병렬로 보낸다. 서로 다른 예약의 대기 시간은 같은 예약의 절반 미만이어야 한다. 이 검사는 잠금의 영향만 분리하며 전체 업무 처리량, 영업일 전환 및 중복 처리 정합성은 통합 검사가 필요하다.

배치 실행과 웹훅이 경합하는 잠금 구간 처리량은 Docker와 `tests/e2e/requirements.txt`를 설치한 뒤 `python -B -m pytest -qs tests/e2e/lock_throughput.py`로 비교한다. 이 실험은 격리한 MySQL에 배치 실행 조인 SQL과 이벤트 지점 잠금, 예약 행 잠금을 실행한다. 이전 방식은 두 경로 모두 지점을 배타 잠금하고, 변경 방식은 배치 행만 배타 잠금하면서 지점은 공유 잠금한다. 변경 방식의 이벤트는 원본별 명명 잠금의 획득·해제도 포함한다.

연결 5개에서 배치 A, 이벤트 A·B·B·C를 병렬 실행한다. A·B·C는 같은 지점의 서로 다른 예약이다. 각 방식은 연결당 3건 예열 후 40건씩 총 200건을 4회씩 실행하고 회차마다 방식 순서를 바꾼다. 예약 잠금 이후 모의 처리 시간은 5ms다. 명명 잠금 충돌(busy), 교착(deadlock), 대기 초과(timeout)가 발생하면 5ms 뒤 다시 시도하며 200번의 시도에도 완료되지 않으면 실패한다. 이 간격은 비교 실험용이며 서버의 실제 스케줄러 주기와 다르다. LOCK458의 success_per_s는 연결 준비 후 첫 실행부터 마지막 완료까지 초당 커밋 수, retry는 다시 시도한 횟수다. 전체 웹훅 서버의 처리량이나 재시도 정책은 별도 검증한다.

로컬 4회 중앙값은 초당 129.85건에서 333.92건으로 증가했다. 두 방식 모두 800건씩 완료했고 교착, 대기 초과와 최종 실패는 0건이었다. 동일 원본의 명명 잠금을 얻지 못한 재시도가 0회에서 298회로 늘었다.

### TC-59 정기 검사 교착 복구 (#493)

SC-59·AC-59는 E2E 실행 환경에서 `python -B -m pytest -q --tb=short tests/e2e/test_check_deadlock.py`로 재현한다. MySQL 트리거로 완료 쓰기에 1213을 1회 또는 3회 주입하고 롤백해도 증가하는 InnoDB AUTO_INCREMENT 값으로 시도 횟수를 확인한다. 실제 잠금 순환을 강제하지 않는다. 기동 전에 저장한 최신·구세대 검사 및 59초 된 검사로 재개 경계를 대조한다.

### TC-60 원객실 수리와 권한 복구 (#498)

SC-60·AC-60은 E2E 실행 환경에서 `python -B -m pytest -q --tb=short tests/e2e/test_room_recovery.py`로 확인한다. 후보 없음과 재고장, 검수 지연, 중복 수신, 회수 지연, 수리와 승인 선후를 재현한다. 상세 API의 사유와 변경 상태를 실제 모의 배정·안내·권한 원장 및 처리 이력과 대조한다. 동일 배정 재발급은 #500 계약을 사용한다.

E2E test foundation CI에서 TC-60·61을 함께 실행한다. 로컬에서도 JDK 21과 Docker로 같은 검사를 실행할 수 있다.

```sh
(cd backend && bash gradlew bootJar)
export E2E_START_COMMAND="python -B -m tools.e2e.stack"
export E2E_CONTROL_COMMAND="python -B -m tools.e2e.control"
python -B -m pytest -q --tb=short tests/e2e/test_room_recovery.py tests/e2e/test_access_reissue.py tests/e2e/test_spare_rooms.py
```

### TC-62 · SC-62 · AC-62 (#504)

기존 E2E 환경에서 `python -B -m pytest -q --tb=short tests/e2e/test_day_rollover.py`를 실행한다.
격리 MySQL 세션의 서울 23시 59분 59초와 자정에 실제 순환을 실행해 이전 승인·다박 원장과 두 지점의 7종 사건을 대조한다.
기존 5건과 40건, 며칠 뒤 재기동, 같은 날 동시 기동, 초기 안내 키 누락을 별도로 검증한다.
승인 배정은 모의 PMS에 직접 반영하며 실제 화면 승인과 후보 조회는 Compose에서 따로 확인한다.
격리 환경에서는 취소 웹훅을 소비하지 않으므로 PMS의 확정 예약과 입실 행을 대조한다.
