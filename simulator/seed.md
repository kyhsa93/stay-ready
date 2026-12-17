# 가상 입실 데이터 초기화 (#331)

일반 기동에서는 자동 실행하지 않는다. 시뮬레이션 전용 MySQL에 [업무 스키마](../database/schema.sql)와 두 이벤트 보완 SQL을 적용한 뒤 저장소 루트에서 실행한다. Python과 PyMySQL 의존성은 [E2E 환경](../tests/e2e/README.md)을 따른다.

```sh
python -m simulator.seed
```

MYSQL_HOST는 127.0.0.1 또는 내부 database 서비스이며 내부 포트는 3306이다. MYSQL_PORT, MYSQL_DATABASE, MYSQL_USER, MYSQL_PWD를 준비한다. 초기화 계정에는 데이터 버전 표 생성 권한이 필요하다. 초기화가 종료 코드 0으로 끝난 경우에만 생성기 기동 단계로 넘어간다. 시드는 격리된 시뮬레이션 검사에서만 실행한다.

[규모와 시드 계약](../docs/design.md)에 따라 기본값은 지점 3곳, 지점당 객실 100개와 예약 80건이다. SIM_PROPERTY_COUNT, SIM_ROOM_COUNT, SIM_RESERVATION_COUNT, SIM_SEED, E2E_CLOCK으로 변경한다. 기존 지점은 유지하며 p1부터 설정한 개수만큼 서울 시간대의 지점을 초기화한다. Compose의 모의 API에도 같은 SIM_PROPERTY_COUNT를 전달한다.

- SC-01·02의 A는 지점별 1203호에 현지 당일 16시부터 이틀간 배정된다. 1205호는 검수 완료된 같은 등급의 빈 객실이다. 나머지 객실 배정은 시드와 지점으로 결정한다. 기존 출입 권한, 안내 발송, 다섯 조건의 확인 결과를 함께 기록한다.
- SC-11·13의 지점 구분과 당일 판정에는 동일한 예약 ID와 객실 번호를 가진 별도 지점, 시작 시각의 서울 날짜를 사용한다. 데이터 버전 stayready-1과 초기 설정을 simulation_seed에 한 번 기록한다.
- 동일한 입력으로 다시 실행하면 운영 도중 변경된 행을 보존한다. 설정이나 버전을 바꾸려면 별도 격리 DB를 준비한다. 충돌이나 오류가 발생하면 버전 행과 업무·모의 데이터를 모두 롤백한다. 초기화 표 자체는 남을 수 있다.

```sh
python -B -m pytest tests/sim_seed.py simulator/test_seed.py -q
```

## 지점 수와 조회 권한

테스트 전용 새 DB에는 상태 검사에 필요한 서울 p1을 먼저 등록하고 시드가 설정된 지점 수까지 추가한다. 기존 볼륨에서 지점을 삭제하지 않는다. 이전 테스트 데이터를 유지하려면 새 프로젝트명을 사용한다. 운영자 조회는 존재하는 지점 중 p1과 p2로 제한한다. 저장소 루트에서 `RUN_PROPERTY_SCOPE=1 python -B -m pytest -q tests/property_scope.py`로 1·2·3개 구성을 대조한다.

테스트 오버레이는 Compose v2.24.4 이상의 `!override`로 초기화 파일과 데이터 마운트를 지정한다. 기본 예제 SQL과 mysql-data는 연결하지 않는다. 기존 simulation-data의 모드별 디렉터리는 그대로 사용한다. 테스트 DB, 고정 주소와 발신자 자격 설정이 모의 서비스와 같은지는 tests/compose_startup.py에서 확인한다.
