# StayReady

비대면 숙박 시설의 체크인 준비 상태를 자동으로 검증하는 운영 도구입니다.

[제품 기획안과 검증 지표는 StayReady Wiki에서 확인하세요.](https://github.com/kyhsa93/stay-ready/wiki)

## 서버 작업 현황

[열린 이슈](https://github.com/kyhsa93/stay-ready/issues)에서 우선순위와 선행 조건을 확인하세요. 단계별 검색에는 종료된 이슈도 포함됩니다.

[1 시나리오](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%201%22) · [2 설계](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%202%22) · [2T 인수 테스트](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%202T%22) · [3A 서버](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%203A%22) · [3C 모의 서비스](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%203C%22) · [4 통합](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20in%3Atitle%20%22%5B%EC%9E%91%EC%97%85%5D%204%22)

## 서버 개발

Kotlin 2.4.21과 Spring Boot 4.2.0을 사용합니다. 현재 서버는 기동 상태 확인만 지원하며 DB나 외부 서비스 연결이 필요 없습니다.

### Docker Compose로 실행

Docker 엔진과 Compose 플러그인을 준비하고 저장소 루트에서 실행합니다. 빌드에는 Alpine 기반 Temurin JDK 21을, 실행에는 Alpine 기반 Temurin JRE 21을 사용합니다. Gradle과 Java 프로세스는 모두 UID와 GID가 10001인 비루트 사용자로 실행됩니다.

Compose는 Linux capability를 모두 제거하고 권한 상승을 차단합니다. 루트 파일 시스템은 읽기 전용이며 서버 임시 파일은 메모리 기반의 `/tmp`에 기록합니다.

```sh
docker compose up --build --wait
curl -fsS http://127.0.0.1:8080/actuator/health
docker compose down
```

정상이면 HTTP 200과 함께 JSON의 `status`가 `UP`입니다. 기본 포트가 사용 중이면 `BACKEND_PORT=18080 docker compose up --build --wait`로 실행하고 확인 주소의 포트도 변경하세요. 로그는 `docker compose logs -f backend`로 확인합니다.

### 로컬에서 개발

JDK 21을 준비하고 저장소 루트에서 다음 명령을 실행합니다. Gradle은 Wrapper가 내려받습니다.

```sh
cd backend
./gradlew clean build
./gradlew bootRun
```

빌드에는 임의 포트에서 실제 HTTP 응답을 확인하는 테스트가 포함됩니다. 실행 중에는 다른 터미널에서 위의 curl 명령으로 확인하고 Ctrl+C로 종료합니다.
