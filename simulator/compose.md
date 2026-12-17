# 모의 서비스 컨테이너 실행 (#330)

SC-36·37·41 검증용 이미지다. 저장소 루트에서 `docker build -t stayready-simulator ./simulator`로 빌드한다. 기본 Compose에서도 `docker compose up`을 실행하면 모의 서비스가 시작된다. 새 기본 볼륨에서는 [예제 예약과 원본](../database/examples.sql)을 함께 초기화한다. 서울과 부산의 PMS·정비·출입·안내 원본은 재기동해도 유지된다.

기본 모드에서는 E2E_CLOCK과 SIM_CLOCK_ORIGIN에 같은 UTC 시각을 사용해 실제 경과 시간에 맞춰 원본을 조회한다. 제어 API와 장애 주입은 꺼 두고 사건 생성기를 실행하지 않는다. 일반 실행은 예제 하나로 고정된다. 격리된 테스트에서만 전용 프로젝트와 두 구성 파일을 함께 지정하고 `SIM_MODE`에 demo, random, chaos 중 하나를 설정한다. 종료할 때도 같은 셸에서 같은 파일과 프로젝트명을 사용한다.

테스트는 일반 예제와 다른 `sr-` 전용 프로젝트명으로 [실행 스크립트](../tools/simulation.sh)를 사용한다. 기동과 종료 모두 같은 셸의 프로젝트명과 SIM_MODE를 유지한다. `up`은 항상 컨테이너를 다시 만들어 이전 네트워크를 참조하는 종료 컨테이너도 교체한다. 데이터 볼륨은 보존하지만 생성기는 새 실행으로 시작한다. 실행 중인 상태만 확인할 때는 `ps`를 사용한다. 일반 종료 명령을 잘못 사용한 경우 같은 프로젝트로 스크립트의 `down` 후 `up`을 실행한다.

## 격리된 내부 네트워크

`SIM_NETWORK=compose`를 명시하면 하나의 프로세스가 네 HTTP 서버를 시작한다. 컨테이너 서비스명은 simulator로 고정하고 DB, 제어 경로와 네 API 모두 호스트에 포트를 게시하지 않는다. 포트 게시 없이 격리된 네트워크에 연결한다.

```json
{"pms":"http://simulator:8101","housekeeping":"http://simulator:8102","access":"http://simulator:8103","messaging":"http://simulator:8104","app":"http://backend:8080"}
```

- E2E_URLS에는 위 JSON을 사용한다. app은 웹훅 목적지이며 사용자 정보·경로·다른 호스트와 포트는 허용하지 않는다. SIM_NETWORK를 생략한 로컬 E2E에서는 기존 127.0.0.1과 동적 포트를 사용한다.
- MYSQL_HOST는 database, MYSQL_PORT는 3306이다. MYSQL_DATABASE, MYSQL_USER, MYSQL_PWD는 준비된 모의 DB와 일치해야 한다. property에 지점이 있어야 준비 검사가 성공한다.
- E2E_CLOCK은 UTC 오프셋이 있는 가상 시각이다. Compose에서는 SIM_PROPERTY_COUNT에 따라 p1부터 지점 ID를 구성한다. 로컬 E2E의 SIM_PROPERTIES는 허용할 지점 ID의 JSON 배열이다.
- E2E_TOKENS에는 worker, pms, housekeeping, access, messaging의 서로 다른 모의 자격을 JSON으로 전달한다. 운영자 계정도 등록하는 경우 별도 값을 쓴다. worker만 모의 API를 호출할 수 있고 각 웹훅은 발신자 전용 자격을 쓴다. 제어 요청은 E2E_CONTROL_ENABLED=1인 경우에만 허용한다.

## 확인과 종료

컨테이너에서 `python -m simulator.health`를 실행한다. 각 포트의 /__ready를 worker로 호출하고 지점 조회와 서비스 식별이 모두 성공하면 종료 코드 0이다. Docker HEALTHCHECK도 같은 명령을 실행한다. SIGTERM을 받으면 기존 종료 절차로 전달 작업과 네 서버를 정리한다.

주소·자격의 사전 검사는 저장소 루트에서 `python -B -m pytest tests/sim_network.py -q`로 실행한다. MySQL을 포함한 회귀 검사는 [기존 실행 안내](README.md)를 따른다.

## 생성 제어와 모드 초기화 (#340)

저장소 루트에서 테스트 전용 프로젝트를 시작한다.

```sh
export SIM_MODE=random FRONTEND_PORT=0 BACKEND_PORT=0
project=sr-random-$(date +%s)
sh tools/simulation.sh "$project" up
sh tools/simulation.sh "$project" logs event-generator
```

로컬 Docker에서 random 생성기 로그에 `생성 제어 준비 완료`가 나온 뒤 제어한다. 먼저 다음 명령으로 신규 생성을 멈춘다.

```sh
sh tools/simulation.sh "$project" kill -s SIGUSR1 event-generator
sh tools/simulation.sh "$project" logs --tail 20 event-generator simulator
```

이미 계획을 기록한 요청은 마무리하며, 모의 서비스와 서버가 기존 웹훅을 계속 처리한다. 설정한 최대 간격보다 오래 관찰해 새 계획이 없는지 확인한다. 재개할 때는 같은 생성기에 다음 신호를 보낸다.

```sh
sh tools/simulation.sh "$project" kill -s SIGUSR2 event-generator
```

같은 프로세스의 다음 순번부터 진행하며 이미 한도를 다 썼다면 추가 발송하지 않는다. 정지 중에도 가상 시계와 다른 사용자의 작업은 진행한다. random·chaos 생성기를 재시작하면 기존 DB를 유지한 채 새 실행 ID로 순번 1부터 시작한다. 생성 한도와 분당 제한도 새로 적용되므로 한도를 소진한 뒤 재시작해도 사건이 더 생길 수 있다. 진행 위치를 유지하려면 위의 일시정지와 재개 신호를 사용한다. [실행별 한도 검증](../docs/design.md#생성기-재시작과-일시정지-433)을 참고한다.

### 선택한 가상 데이터 삭제

다시 시드할 프로젝트와 모드가 정확한지 확인한다. 아래의 두 번째 명령은 해당 모드의 시뮬레이션 DB와 시계 기준을 영구 삭제한다. 일반 종료에는 첫 번째 명령만 사용한다. 실행 중 같은 프로젝트에서 다른 명령으로 서비스를 시작하지 않는다.

```sh
sh tools/simulation.sh "$project" down
python3 -m simulator.local_control "$project" random
```

모드는 demo, random, chaos 중 하나다. 두 전용 볼륨의 프로젝트·용도 라벨과 로컬 드라이버를 확인하며 연결된 컨테이너가 있으면 거부한다. 기본 mysql-data는 마운트하지 않는다. 같은 프로젝트와 모드로 다시 시작하면 시드와 시간 기준을 새로 만든다. 초기 시각과 시드, 가중치와 간격, 외부 입력을 동일하게 지정해 계획을 비교한다.

## chaos 장애 확인

격리된 테스트에서 `SIM_MODE=chaos`일 때만 주입한다. WEBHOOK_DUPLICATE_PROBABILITY와 WEBHOOK_DELAY_PROBABILITY는 최초 전송마다 독립 추첨하며 각각 같은 이벤트 한 번 추가 전송과 30초 보류를 뜻한다. 두 값을 0으로 두면 CHAOS_FAULTS에 선택한 장애만 확인할 수 있다.

- reverse는 버전이 있는 첫 이벤트를 보류한다. 30초 안에 같은 발신자·지점·원본의 상위 버전이 도착하면 상위 버전의 전송 시각에 두 이벤트를 최신순으로 함께 전송한다. 상위 버전에 지연이 적용되면 두 이벤트 모두 그 지연이 끝날 때까지 기다린다. 상위 버전이 도착하지 않으면 30초 뒤 보류를 해제한다.
- response-loss는 첫 안내 발송 성공 후 연결을 끊는다. transient와 permanent는 첫 작업에 각각 재시도 가능 또는 불가능한 실패를 적용한다.
- candidate-taken은 검토 중인 제안의 지점·등급·기간에 해당하는 공실 재조회 시 다른 예약으로 배정을 변경한다. candidate-occupied 로그의 eventId로 PMS 변경 내역을 확인한다.

시뮬레이터의 JSON 로그에서 kind가 fault인 행의 sequence와 target으로 장애 적용 순서와 대상을 확인한다. 종료 시 target이 null이면 해당 요청이 없어 주입하지 못했다. 보류 중인 이벤트는 DB에 미전송 상태로 남고 프로세스를 재시작하면 추첨과 일회성 장애 선택이 초기화된다.

## 테스트 이미지의 수명

격리 프로젝트의 configure가 simulator 이미지를 한 번 빌드한다. seed, simulator, event-generator는 같은 프로젝트의 configure 이미지 태그를 로컬에서 사용한다. Compose 기본 프로젝트별 이미지 이름을 사용하므로 호환 모드로 이름 구분자를 변경하지 않는다. 자동 검사는 임시 프로젝트를 최종 정리할 때만 `down --volumes --rmi local`을 사용한다. 일반 종료와 재기동 사이에는 볼륨과 이미지를 유지한다.
