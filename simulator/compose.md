# 모의 서비스 컨테이너 실행 (#330)

SC-36·37·41 검증용 이미지다. 저장소 루트에서 `docker build -t stayready-simulator ./simulator`로 빌드한다. 기본 Compose 서비스에는 자동으로 추가되지 않는다. 프로필과 시계 연결은 #332에서 구성한다.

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
