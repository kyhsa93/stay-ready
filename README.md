# StayReady

비대면 숙박 시설의 체크인 준비 상태를 자동으로 검증하는 운영 도구입니다.

[제품 기획안과 검증 지표는 StayReady Wiki에서 확인하세요.](https://github.com/kyhsa93/stay-ready/wiki)

[운영 화면 시연과 검증 기록](docs/operator-demo.md)에서 1203호 고장, 1205호 승인과 재검사, 다른 예약의 후보 선점을 재현할 수 있습니다.

## 서버 작업 현황

[열린 이슈](https://github.com/kyhsa93/stay-ready/issues)에서 우선순위와 선행 조건을 확인하세요. 단계별 검색에는 종료된 이슈도 포함됩니다.

[1 시나리오](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%201%22) · [2 설계](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%202%22) · [2T 인수 테스트](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%202T%22) · [3A 서버](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%203A%22) · [3C 모의 서비스](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%203C%22) · [4 통합](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%204%22)

## 서버 개발

Kotlin 2.4.21과 Spring Boot 4.2.0을 사용합니다. 기본 기동으로 서버 상태를 확인할 수 있습니다. 예약 판정과 객실 변경을 검증하려면 아래 통합 테스트를 실행하세요.

### 서버와 네 모의 서비스 통합 실행

Git, Bash, JDK 21, Python 3.12 이상과 venv, Docker 엔진이 필요합니다. java와 python3가 해당 버전을 가리키는지 확인하세요. 초기 실행에는 Gradle과 Python 의존성, MySQL 이미지 및 고정 리비전의 Wiki DDL을 내려받을 수 있어야 합니다. Docker가 기본 소켓을 사용하지 않으면 DOCKER_HOST를 설정하세요.

저장소 루트에서 아래 명령을 실행하면 임시 가상 환경을 만들고 서버를 빌드한 뒤 전체 인수 테스트를 실행합니다.

```sh
bash tools/e2e/run.sh
```

1203호 고장부터 1205호 안내까지 확인하려면 다음 명령을 실행하세요.

```sh
bash tools/e2e/run.sh -k test_success_webhook_before_original_http_response -v
```

이 검사는 1203호 고장 웹훅을 보내고 제안된 객실 변경을 HTTP로 승인합니다. 출입 권한 발급 성공 웹훅이 원래 응답보다 먼저 도착해도 MySQL에서 발급 시도 1건, 변경 완료, 안내 작업 1건과 1205호 안내 성공 1건을 확인합니다.

테스트는 가상 예약과 Testcontainers MySQL을 사용합니다. 각 사례에서 독립 DB를 만들고 HTTP가 필요한 경우 앱과 PMS·정비·출입·메시지 모의 서비스를 서로 다른 루프백 포트에 띄웁니다. 사례 종료 시 프로세스와 DB를, 세션 종료 시 컨테이너와 임시 가상 환경을 정리합니다. [로컬 제어 API](docs/e2e/openapi.yaml)는 테스트에서만 켭니다. [검사기 설명](docs/architecture-checks.md)에 따라 `bash tools/architecture/check.sh`를 별도로 실행하세요. 이 명령은 빌드 디렉터리를 초기화하므로 통합 테스트가 끝난 뒤 실행합니다.

### Docker Compose로 운영 화면, 서버와 MySQL 실행

Docker 엔진과 Compose 플러그인을 준비하고 저장소 루트에서 실행합니다. 호스트에 Node.js, npm, JDK를 설치할 필요가 없습니다. 첫 빌드는 Node.js 24와 Temurin 21 이미지 및 잠금 파일에 지정된 npm 패키지와 Gradle 의존성을 내려받습니다.

```sh
docker compose up --build --wait
docker compose ps
```

MySQL과 LocalStack이 준비되고 secret-init이 성공하면 모의 서비스, 서버와 운영 화면이 차례로 시작합니다. 상시 서비스 다섯 개가 healthy가 되면 [운영 화면](http://127.0.0.1:3000/)에서 서울과 부산을 확인합니다. 아래 명령으로 서버 상태와 Next.js를 거친 지점 조회를 검증합니다.

```sh
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS http://127.0.0.1:3000/api/v1/properties
```

새 기본 볼륨에서 `docker compose up`을 실행하면 [예제 예약](database/examples.sql)이 자동으로 등록됩니다. 서울과 부산의 입실 예정 목록에서 지점별로 준비 완료 1건과 청소 미완료 1건을 열어 보세요. 입실일은 처음 기동한 날(한국 시간)이며 입실 시각은 16시입니다. 기본 구성은 내부 가상 PMS·정비·출입·안내 서비스와 연동하며 사건 생성기는 실행하지 않습니다. 예제 원본이 없는 기존 볼륨에는 자동으로 원본을 추가하지 않습니다. 1203호 고장부터 승인까지 시연하려면 [고정 데모](simulator/demo.md)를 사용하세요.

### 기본 예제로 객실 변경 체험하기

새 기본 볼륨에 서울 3건, 부산 2건이 등록됩니다. 무작위 사건 없이 서울의 1207호 고장이 이미 접수된 상태로 시작합니다. 실제 고객에게 안내를 보내지 않습니다.

1. 서울 지점에서 **긴급** 필터를 선택하고 **SAMPLE-1207**의 객실 사용 불가 사유를 확인합니다.
2. **객실 변경 확인**에서 **1209호**를 선택하고 **승인 검토**를 누릅니다. 취소하면 1207호 배정이 유지되고 변경 안내가 발송되지 않습니다. 안전을 위해 기존 출입 권한은 승인 전에 회수될 수 있습니다.
3. 다시 검토하고 **승인**을 한 번 누릅니다. 배정 변경과 이전 권한 회수가 모두 확인되면 새 권한이 발급되고 가상 변경 안내가 한 번 발송됩니다.
4. **준비 완료**가 표시되면 예약 상세에서 새 객실과 **이력 보기**를 확인하고 **입실 준비 재검사**를 눌러 종료 결과를 확인합니다.

같은 프로젝트로 재기동하면 처리 결과가 유지됩니다. 다시 승인 전부터 체험하거나 이전 버전의 볼륨을 보존하려면 아래와 같이 새 프로젝트로 실행합니다.

```sh
docker compose down
project=stayready-example-$(date +%s)
docker compose -p "$project" up --build --wait
docker compose -p "$project" ps
```

확인 후 같은 셸에서 `docker compose -p "$project" down`으로 종료합니다. 이 예제 프로젝트의 데이터까지 영구 삭제하려면 프로젝트 이름을 확인한 후에만 종료 명령에 `--volumes`를 추가하세요.

- MySQL은 내부 주소 `database:3306`에서만 접근합니다. 빈 `mysql-data` 볼륨의 첫 기동에 [E2E 기준 위키 DDL](https://github.com/kyhsa93/stay-ready/wiki/Database-DDL/877cdf6409748f4ac9146c06ba8760ca8d188f9e) 리비전 `877cdf6`에서 추출한 `database/schema.sql`, Inbox·Outbox 보완 SQL, `database/properties.sql`, 기본 모드 전용 `database/examples.sql` 순서로 적용합니다. 일반 종료와 재시작 시 데이터는 유지됩니다. 기존 볼륨에 스키마 변경이나 비밀번호 변경은 자동 적용되지 않습니다.
- 기본 자격은 로컬 가상 데이터 전용입니다. 최초 기동 전에 `STAYREADY_DB_PASSWORD`로 앱 계정 비밀번호를 지정할 수 있습니다. `STAYREADY_OPERATOR_TOKEN`은 두 지점에 접근하는 모의 운영자 값이며 Next.js 서버와 백엔드가 공유합니다. 영문·숫자·하이픈으로 구성된 모의 값을 사용하세요.
- 브라우저는 같은 출처의 /api/v1 경로를 호출합니다. Next.js 서버는 내부 주소 http://backend:8080 으로 전달합니다. DB 초기화 로그에 관리자 임시 비밀번호가 포함될 수 있으므로 로그 원문을 공유하지 마세요.

```sh
docker compose logs -f frontend backend
```

로그 확인을 마치면 Ctrl+C를 누르고 아래 명령으로 종료합니다.

```sh
docker compose down
```

기본 포트가 사용 중이면 `FRONTEND_PORT=13000 BACKEND_PORT=18080 docker compose up --build -d`로 실행합니다. 접속 주소는 http://127.0.0.1:13000/ 과 http://127.0.0.1:18080/actuator/health 입니다. 화면 없이 서버와 DB만 필요하면 다음을 실행합니다.

```sh
docker compose up --build --wait backend
curl -fsS http://127.0.0.1:8080/actuator/health
docker compose down
```

### 서버 시작과 시크릿

정상 기동 시 서버는 Secrets Manager에서 시크릿을 한 번 읽습니다. 설정 변경은 서버를 재시작해야 반영됩니다. 별도 초기화 작업이 기존 값을 조회해 등록하거나 갱신하는 요청은 서버의 조회와 구분합니다. LocalStack 상태 검사는 내부 `/_localstack/health`를 사용하므로 주기적으로 시크릿 목록을 요청하지 않습니다.

Compose는 호스트 AWS 설정을 사용하지 않습니다. 포트를 공개하지 않는 LocalStack에 [초기화 작업](tools/local_secret.py)이 같은 값이면 새 버전을 만들지 않고 가상 시크릿을 등록합니다. 기존 MySQL 볼륨은 처음 설정한 비밀번호를 계속 사용해야 합니다. 로컬 기본값은 아래와 같습니다.

```json
{"dbPassword":"local-stayready","tokens":{"both":"local-operator"}}
```

| 환경 | 필수 설정과 조회 경로 |
|---|---|
| Compose | STAYREADY_SECRET_SOURCE=localstack, AWS_REGION=ap-northeast-2, STAYREADY_SECRET_ID=stayready/local. 컨테이너 내부 http://localstack:4566 주소와 모의 자격만 사용합니다. |
| AWS 설정 계약 | STAYREADY_SECRET_SOURCE=aws, AWS_REGION과 STAYREADY_SECRET_ID를 지정합니다. SDK 기본 자격 증명 체인의 실행 역할에 대상 시크릿 ARN의 secretsmanager:GetSecretValue 권한만 부여합니다. 실제 AWS 검증은 범위에서 제외합니다. |
| 독립 검사 | Gradle 테스트 전용 클래스패스와 루프백 E2E 실행기에서만 테스트 자격을 주입합니다. 일반 서버 기동에는 MYSQL_PWD·E2E_TOKENS를 직접 전달하지 않습니다. |

DB 주소·포트·이름·사용자는 MYSQL_HOST, MYSQL_PORT, MYSQL_DATABASE, MYSQL_USER로 별도 설정합니다. 모의 서비스 연동에는 tokens 안에 worker, pms, housekeeping, access, messaging을 추가합니다. 토큰은 역할마다 서로 다른 값이 필요합니다. Spring 설정 치환을 막기 위해 비밀번호와 토큰에 `${...}` 형식을 사용하지 마세요. [시크릿 계약](docs/design.md#서버-기동-시-시크릿-조회-345)을 참고하세요.

서버는 시작할 때 한 번 조회합니다. LocalStack에서 가상 값을 바꿨다면 `docker compose restart backend`로 다시 읽습니다. 운영자 토큰 변경 시 Next.js도 같은 값으로 설정해야 합니다. 전체 환경을 내렸다가 올리면 초기화 작업이 Compose 입력값으로 다시 등록합니다. 조회 실패 시 서버는 기동을 중단합니다. `docker compose ps -a`와 `docker compose logs backend secret-init`으로 준비 상태와 오류 분류를 확인합니다. 로그나 시크릿 원문은 공유하지 마세요.

LocalStack만 재시작하면 메모리의 가상 시크릿이 사라질 수 있습니다. 실행 중인 서버는 시작할 때 읽은 설정을 계속 사용하지만, 이때 서버만 재시작하면 시크릿을 찾지 못해 종료됩니다. 같은 프로젝트와 기존 DB 비밀번호로 아래 명령을 실행하세요. 초기화 작업이 Compose 설정으로 시크릿을 다시 등록하고 기존 DB 볼륨을 유지합니다. LocalStack에서만 바꾼 값은 복원되지 않습니다.

```sh
docker compose up --wait
docker compose ps -a
curl -fsS "http://127.0.0.1:${FRONTEND_PORT:-3000}/api/v1/properties"
```

격리된 새 프로젝트에서 서버 재시작, 토큰 교체, DB 보존, 잘못된 시크릿과 접근 거부를 확인하려면 [검사 환경](tests/README.md)을 준비하고 루트에서 다음 명령을 실행합니다.

```sh
RUN_LOCAL_SECRETS=1 python -B -m pytest tests/secret_startup.py -q
```

### 실행 모드별 설정 검증

일반 설정 오류는 시크릿을 조회하기 전에 키별로 함께 보고합니다. 자격 검증에 실패하면 DB 풀과 작업 스케줄러가 시작되지 않습니다. 잘못된 값을 빈 문자열로 두면 오류가 발생하므로 기본값을 쓸 선택 키는 생략하세요.

| 모드 | 필수 설정과 제한 |
|---|---|
| 모의 연동 없는 업무 서버 | 앞의 시크릿 소스·리전·식별자 및 아래 DB 필수 키를 지정합니다. AWS_REGION은 ap-northeast-2와 같은 소문자 리전, STAYREADY_SECRET_ID는 공백이 아닌 문자열입니다. 평문 DB 비밀번호·토큰과 엔드포인트 재지정은 거부합니다. 모의 연동은 꺼져 있습니다. |
| 기본 Compose 및 시뮬레이션 | localstack, SIM_NETWORK=compose, MYSQL_HOST=database, MYSQL_PORT=3306과 가상 시각 및 내부 주소 5개를 사용합니다. [시뮬레이터 주소](simulator/compose.md)를 참고하세요. |
| 루프백 통합 테스트 | [실행기](tools/e2e/stack.py)가 명령행에서 test와 서버 주소 127.0.0.1을 지정합니다. MYSQL_HOST는 localhost 또는 127.0.0.1입니다. MYSQL_PWD와 E2E_TOKENS는 격리 환경에서만 주입하며 DB 비밀번호와 역할별 모의 자격을 사용합니다. |
| 독립 테스트 | 테스트 클래스패스의 표식과 시크릿 소스 생략을 함께 확인합니다. 이 경로에서만 DB 없는 독립 검사를 실행할 수 있습니다. |

아래 정수의 상한은 별도 표기가 없으면 2147483647입니다. HTTP 키의 SERVICE에는 PMS, HOUSEKEEPING, ACCESS, MESSAGING을 각각 대입합니다.

| 키 | 자료형과 허용 범위 | 생략 시 |
|---|---|---|
| MYSQL_HOST, MYSQL_USER | 호스트는 [A-Za-z0-9._-]+이고 대소문자와 관계없이 false 금지, 사용자명은 공백 금지 | DB 사용 시 필수 |
| MYSQL_PORT | 정수 1~65535 | DB 사용 시 필수 |
| MYSQL_DATABASE | 영문·숫자·밑줄·하이픈 문자열 | DB 사용 시 필수 |
| MYSQL_POOL_MAX_SIZE | 정수 1 이상 | 10 |
| MYSQL_POOL_MIN_IDLE | 정수 0부터 최대 연결 수까지 | 최대 연결 수 |
| MYSQL_POOL_CONNECTION_TIMEOUT_MS | 정수 250 이상 | 30000 |
| MYSQL_POOL_MAX_LIFETIME_MS | 정수 30000 이상 | 1800000 |
| HTTP_SERVICE_MAX_CONCURRENT | 정수 1 이상 | 8 |
| HTTP_SERVICE_PERMIT_TIMEOUT_MS | 정수 0 이상 | 500 |
| E2E_CLOCK | UTC 오프셋이 있는 ISO 8601 시각 | 모의 연동 시 필수, 그 외 시스템 시계 |
| E2E_URLS | app·pms·housekeeping·access·messaging 주소를 담은 JSON 객체. 루프백은 http://127.0.0.1 및 포트 1~65535 | 모의 연동 시 필수, 그 외 사용 금지 |
| E2E_CONTROL_ENABLED | 0 또는 1, 활성화는 로컬 테스트 전용 | 0 |
| stayready.workflow.enabled | true 또는 false | 모의 연동 시 true, 그 외 false만 허용 |

예를 들어 기본 환경에서 아래 명령은 포트와 풀 크기 오류를 함께 출력하고 실패해야 합니다. 호스트 AWS 설정이나 실제 자격은 필요하지 않습니다.

```sh
docker compose run --rm --no-deps -e MYSQL_PORT=0 -e MYSQL_POOL_MAX_SIZE=0 backend
```

### 격리한 시뮬레이션 환경

같은 프로젝트에서 기본 구성과 다른 프로필을 동시에 시작하면 기존 서비스가 재사용될 수 있습니다. 실행마다 별도 프로젝트명을 지정하거나 기존 모드를 지정해 먼저 내리세요. 호스트 포트는 사용하지 않는 두 개를 지정합니다.

```sh
export FRONTEND_PORT=13000 BACKEND_PORT=18080
docker compose -p stayready-demo --profile demo up --build --wait
docker compose -p stayready-demo --profile demo ps -a
curl -fsS http://127.0.0.1:13000/api/v1/properties/p1/readiness-summary
docker compose -p stayready-demo --profile demo logs event-generator simulator
docker compose -p stayready-demo --profile demo down
```

선택값은 demo, random, chaos 중 하나입니다. CLI 대신 `COMPOSE_PROFILES=random`처럼 지정할 수 있습니다. Compose가 알 수 없는 CLI 프로필을 무시할 수 있으므로 실행 전에 이름을 확인하세요. 둘 이상 선택하거나 환경과 CLI가 다른 모드를 지정하면 설정 검증이 실패합니다.

- reset-mode가 임시 선택 기록을 지운 뒤 선택한 서비스가 모드를 표시합니다. configure가 [설정 한도](docs/design.md#설정과-상한)를 검사하고 공통 시계 설정을 기록합니다. 이 일회성 작업과 secret-init, seed는 정상 완료 시 종료 코드가 0입니다.
- 기본 DB는 mysql-data에 유지합니다. 시뮬레이션 DB는 프로젝트의 simulation-data 안에서 모드별로 분리합니다. 가상 시작 시각 E2E_CLOCK은 기본 2026-12-16T15:30:00+09:00입니다. mode-data의 모드별 UTC 기준 시각 이후 경과한 시간을 모의 API와 서버가 함께 더합니다. 종료해 둔 동안에도 시간은 흐릅니다. 시드나 시작 시각을 바꾸려면 새 프로젝트명을 사용합니다.
- 네 모의 API와 제어 경로는 컨테이너 내부에서만 접근합니다. 생성기는 simulator와 backend의 준비 확인 뒤 시작합니다. [demo](simulator/demo.md)는 1203호 고장 후 운영자 승인을 기다립니다. random은 예약 시각 변경·취소·배정 변경·정비 변경을 요청합니다. chaos는 [장애 주입 설정](simulator/compose.md)에 따라 같은 사건에 장애를 적용합니다. 운영자 승인은 자동 제출하지 않습니다.
- [격리 기동 검사](tests/README.md#compose-기동-범위-332)는 가상 고장을 요청한 뒤 웹훅 전달과 재전송, 서울 자정의 당일 예약 전환, 기본 DB 보존을 확인합니다. 일반 종료 명령은 볼륨을 지우지 않습니다.

무작위 사건을 비교하려면 서로 다른 프로젝트명으로 다음 예시를 두 번 실행합니다. 가상 데이터만 사용하며 실행 중인 다른 프로젝트와 호스트 포트가 겹치지 않게 합니다.

```sh
SIM_SEED=tc329 EVENT_INTERVAL_MIN_SECONDS=1 EVENT_INTERVAL_MAX_SECONDS=1 EVENT_MAX_COUNT=3 docker compose -p stayready-random --profile random up --build --wait
docker compose -p stayready-random --profile random logs -f event-generator
```

계획 3건을 확인한 뒤 Ctrl+C로 로그 보기를 종료하고 `docker compose -p stayready-random --profile random down`을 실행합니다. 계획은 요청 전 기록이며 실제 원본 반영은 committed로 확인합니다. 전송 실패나 미전달 100건 이상이면 새 변경을 보류합니다. [가중치와 속도 제한](docs/design.md#설정과-상한)을 참고하세요.

### 모의 서비스 네 개와 운영 화면 연결

새 로컬 프로젝트에서 다음 명령을 실행합니다. 예시의 포트 두 개가 비어 있어야 합니다. demo 프로필의 simulator 컨테이너 하나가 PMS·정비·출입·안내 API를 제공합니다. 화면은 Next.js를 거쳐 실제 로컬 서버를 호출합니다.

```sh
export COMPOSE_PROFILES=demo SIM_PROPERTY_COUNT=1 SIM_ROOM_COUNT=3 SIM_RESERVATION_COUNT=2
export FRONTEND_PORT=13001 BACKEND_PORT=18001
docker compose -p stayready-operator up --build --wait frontend simulator
curl -fsS http://127.0.0.1:13001/api/v1/properties/p1/arrivals/A
```

브라우저에서 [서울의 예약 A](http://127.0.0.1:13001/properties/p1/arrivals/A)를 엽니다. 1203호의 준비 상태와 마지막 검사 시각을 확인합니다. 브라우저의 변경 요청은 로컬 주소와 공개 포트가 일치할 때만 전달됩니다. 확인 후 같은 셸에서 `docker compose -p stayready-operator down`을 실행합니다. 다른 테스트를 시작하기 전에 위 환경 변수를 해제하거나 새 셸을 엽니다.

### 모드별 결과 재현

[검사 환경과 결과](tests/README.md#모드별-모의-원본과-화면-대조-339)에 따라 Chromium과 Python 의존성을 설치하고 저장소 루트에서 실행합니다.

```sh
RUN_DEFAULT_SEED=1 RUN_PROFILE_CHECK=1 python -B -m pytest -qs tests/profile_check.py
```

기본·demo·random·chaos를 순서대로 별도 프로젝트에서 기동하고 검사한 프로젝트의 볼륨만 제거합니다. 같은 시드의 취소 2건을 random에서는 2회, 중복 확률 1인 chaos에서는 4회 전달합니다. 두 모드 모두 수신은 2건이고 신규 안내는 없습니다. [사건별 추적](simulator/trace.md)과 [일시정지·재개 및 초기화](simulator/compose.md)도 확인할 수 있습니다.

### 로컬에서 개발

JDK 21을 준비하고 저장소 루트에서 다음 명령을 실행합니다. Gradle은 Wrapper가 내려받습니다.

```sh
cd backend
./gradlew clean build
cd ..
docker compose up --build --wait backend
```

빌드에는 임의 포트에서 실제 HTTP 응답을 확인하는 테스트가 포함됩니다. 위의 curl 명령으로 확인하고 docker compose down으로 종료합니다.

### 평가자 전용 효과 검증 화면

운영자 화면과 별개로 로컬 평가자 인스턴스를 실행합니다. 가상 실행 데이터와 해당 지점의 평가자 자격이 준비된 모의 백엔드가 필요합니다. 기본 Compose는 운영자 전용이며 평가 자격을 발급하지 않습니다.

frontend에서 제품 빌드 후 STAYREADY_API_ORIGIN을 모의 서버 주소(예: http://127.0.0.1:8080)로 지정합니다. 서버 환경의 STAYREADY_EVALUATOR_TOKEN에 모의 평가자 값만 설정하고 STAYREADY_OPERATOR_TOKEN은 해제합니다. `npm run start -- --hostname 127.0.0.1 --port 3101`로 시작하고 브라우저에서 `http://127.0.0.1:3101/evaluation-runs/run1`을 엽니다. run1은 준비한 실행 ID로 바꿉니다. 두 자격이 함께 있거나 평가 자격이 없으면 403을 반환합니다. 가상 표본과 거부 응답은 `npx playwright test evaluation.spec.ts`로 확인할 수 있습니다.
