# 무작위 실행의 사건 추적

가상 데이터만 사용하는 독립 프로젝트를 매번 새로 만든다. 예시는 저장소 루트에서 유휴 포트와 임의의 새 프로젝트명을 사용한다.

```sh
export SIM_MODE=random FRONTEND_PORT=0 BACKEND_PORT=0
export SIM_SEED=tc329 EVENT_INTERVAL_MIN_SECONDS=1 EVENT_INTERVAL_MAX_SECONDS=1 EVENT_MAX_COUNT=3
project=sr-trace-$(date +%s)
docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" up --build --wait
docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" logs --no-log-prefix --no-color event-generator |
  docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" exec -T simulator python -m simulator.trace
docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" down
```

로그에서 kind가 run인 행의 runId, version, settings와 시작 시각을 기록한다. 같은 설정과 초기 데이터로 재현할 때는 프로젝트명을 바꾸고 E2E_CLOCK은 유지한다. 계획 순서와 예정 시각을 비교하며 실행 ID와 실제 도착 시각은 달라질 수 있다. DB에 남아 있는 이전 실행의 효과를 섞지 않도록 프로젝트를 재사용하지 않는다.

- 요약은 입력의 마지막 실행을 선택한다. generated는 계획 수, committed는 모의 원본 커밋 응답 수, failed는 거절 또는 응답 미확인 수다. 응답 유실 시 원본이 실제로 커밋됐을 수 있다.
- events의 sequence와 producer, eventId, sourceVersion으로 원본을 검산한다. attempts는 HTTP 전송 시도 합, received는 수신이 확인된 고유 사건 수, processed는 구독자별 처리 건수다. 동일한 이벤트 ID라도 발신자가 다르면 따로 센다. receivedAt과 deliveredAt은 각각 최초 수신 시각과 발신 측 전달 확인 시각이다.
- waiting은 결과가 없는 계획과 수신 또는 두 구독자의 처리가 끝나지 않은 사건 수다. retries와 quarantined는 아직 해결되지 않은 구독자별 실패 시도 합과 격리 건수다. 처리 중에는 같은 명령으로 다시 확인한다.
- newNotices는 가상 시작 시각 이후 이 프로젝트에서 실제로 발송한 신규 안내 건수다. 초기 안내는 제외하고 개별 사건과의 인과관계는 추정하지 않는다. 중복 전송 횟수와 구분한다.
- 표준 입력에는 해당 생성기의 JSON 로그만 전달한다. 인증 정보나 요청 원문은 기록하지 않는다. 원본 버전 또는 사건 식별자가 일치하지 않으면 요약 생성을 중단한다.

격리된 실제 DB와의 대조는 `RUN_SIM_TRACE=1 python -B -m pytest tests/simulation_trace.py -q`로 실행한다.
