# StayReady

비대면 숙박 시설의 체크인 준비 상태를 자동으로 검증하는 운영 도구입니다.

[제품 기획안과 검증 지표는 StayReady Wiki에서 확인하세요.](https://github.com/kyhsa93/stay-ready/wiki)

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

### Docker Compose로 운영 화면과 서버 실행

Docker 엔진과 Compose 플러그인을 준비하고 저장소 루트에서 실행합니다. 호스트에 Node.js, npm, JDK를 설치할 필요가 없습니다. 첫 빌드는 Node.js 24와 Temurin 21 이미지 및 잠금 파일에 지정된 npm 패키지와 Gradle 의존성을 내려받습니다.

```sh
docker compose up --build -d
docker compose ps
```

두 서비스가 healthy가 되면 [운영 화면](http://127.0.0.1:3000/)을 엽니다. [서버 상태](http://127.0.0.1:8080/actuator/health)의 status는 UP입니다. 기본 구성은 화면과 서버만 시작합니다. 모의 데이터와 서비스가 없으면 홈이 열려도 지점 조회가 실패할 수 있습니다. 이때는 아래 명령으로 두 서비스의 로그를 확인합니다.

```sh
docker compose logs -f frontend backend
```

브라우저는 같은 출처의 /api/v1 경로를 호출합니다. Next.js 서버만 내부 주소 http://backend:8080 을 사용합니다. 모의 인증값이 필요하면 실행 시 STAYREADY_OPERATOR_TOKEN 환경 변수로 전달합니다. 두 컨테이너는 비루트 사용자로 실행하며 루트 파일 시스템은 읽기 전용입니다.

로그 확인을 마치면 Ctrl+C를 누르고 아래 명령으로 종료합니다.

```sh
docker compose down
```

기본 포트가 사용 중이면 `FRONTEND_PORT=13000 BACKEND_PORT=18080 docker compose up --build -d`로 실행합니다. 접속 주소는 http://127.0.0.1:13000/ 과 http://127.0.0.1:18080/actuator/health 입니다. 서버만 필요하면 다음을 실행합니다.

```sh
docker compose up --build --wait backend
curl -fsS http://127.0.0.1:8080/actuator/health
docker compose down
```

### 로컬에서 개발

JDK 21을 준비하고 저장소 루트에서 다음 명령을 실행합니다. Gradle은 Wrapper가 내려받습니다.

```sh
cd backend
./gradlew clean build
./gradlew bootRun
```

빌드에는 임의 포트에서 실제 HTTP 응답을 확인하는 테스트가 포함됩니다. 실행 중에는 다른 터미널에서 위의 curl 명령으로 확인하고 Ctrl+C로 종료합니다.
