# 서버 개발 전 인수 테스트

Docker와 Python 3.12 환경에서 저장소 루트에서 실행한다.

```sh
python3 -m venv /tmp/stay-ready-e2e
/tmp/stay-ready-e2e/bin/pip install -r tests/e2e/requirements.txt
/tmp/stay-ready-e2e/bin/python -m pytest tests/e2e --collect-only -q
/tmp/stay-ready-e2e/bin/python -m pytest tests/e2e/test_foundation.py tests/e2e/test_webhooks.py::test_webhook_seed_integrity -q
/tmp/stay-ready-e2e/bin/python -m pytest tests/e2e -q
```

Testcontainers가 MySQL 컨테이너를 시작한다. 각 케이스는 독립 데이터베이스에 위키의 고정 리비전에서 검증한 DDL을 적용한다. Docker 기본 소켓 대신 OrbStack을 사용하는 환경에서는 DOCKER_HOST를 해당 소켓으로 지정한다. CI에서는 테스트 수집과 실제 DB 초기화 및 제약조건 검사를 수행한다.

운영자 API는 test_operator.py와 test_operator_variants.py, 웹훅 수신과 재전송은 test_webhooks.py, 모의 서비스 조회·명령 및 배치는 test_services.py, 객실 변경 경합·복구는 test_change_recovery.py와 test_handoff.py에서 검증한다.

전체 인수 테스트에는 테스트별로 앱과 네 모의 서비스를 시작하는 E2E_START_COMMAND가 필요하다. 실행기는 환경 변수 E2E_URLS에 지정된 주소에서 서비스를 열고 MYSQL_HOST, MYSQL_PORT, MYSQL_DATABASE, MYSQL_USER, MYSQL_PWD로 해당 케이스의 DB에 연결한다. E2E_TOKENS는 역할별 토큰 JSON이고 E2E_CLOCK은 시나리오의 기준 시각이다. 실행기는 테스트가 끝날 때까지 포그라운드에서 실행한다.

시간 이동, 작업자 일시 정지, 통신 장애 주입 테스트는 E2E_CONTROL_COMMAND의 표준 입력에 service, action, details 필드가 있는 JSON을 전달한다. 조회 명령은 표준 출력에 JSON으로 응답한다. 구체적인 명령 인자와 기대 결과는 각 테스트의 env.control 호출에 정의한다. 서버와 실행기가 준비되기 전에는 HTTP 연결 및 제어 명령 단계에서 실패한다.

평가 집계 시나리오의 `app/run-evaluation` 제어 명령은 예약별 준비 상태 변경·취소·검토 시간, 실제 문제 목록, 관측 기록을 제품의 실험 실행기에 전달하고 저장이 끝나면 반환한다. 제어기가 지표나 사례를 직접 계산하거나 결과 테이블에 넣으면 이 테스트의 검증 목적이 사라진다. 테스트는 TC-35·45의 독립 기대값을 MySQL과 GET 응답 양쪽에 대조한다.
