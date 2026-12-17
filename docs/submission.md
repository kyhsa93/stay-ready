# 제출 전 점검 기록

2026-12-17에 [README가 병합된 main](https://github.com/kyhsa93/stay-ready/commit/2947dbdbd8d3b8a7dd696841a615e2974223cb81)을 새 디렉터리에 복제했다. 새 Compose 프로젝트와 빈 볼륨에서 가상 예약과 모의 서비스만 사용했다. 호스트의 Docker 빌드 캐시는 유지했다.

## 제출 자료

- [빠른 실행](../README.md#빠른-실행)과 [시연 순서](demo.md)를 시작점으로 삼았다. 테스트 범위와 최초 실패 및 후속 검사는 [검증 보고서](verification.md)와 [인수 결과](acceptance.md)에 정리했다.
- 이 기록을 추가하기 전 README와 제출 관련 문서 7개의 파일 경로, 로컬 제목 링크, Wiki 복제본(`28ddd02`)의 문서 경로 96건을 확인했다. 외부 URL 등의 나머지 19건은 자동 검사에서 제외했다. 셸 블록 20개의 구문은 `bash -n`으로 확인했다.
- [운영 화면](screens/README.md) PNG 4장의 너비는 모두 1280px였다. `git ls-files`에서 .env, .key, .pem, .DS_Store, node_modules, 로그(.log), 하위 build 디렉터리와 .pyc 파일은 발견되지 않았다.
- 해당 커밋의 [Gitleaks](https://github.com/kyhsa93/stay-ready/actions/runs/50060894014)와 [No comments](https://github.com/kyhsa93/stay-ready/actions/runs/50060893965)가 통과했다.

## 당시 실행 환경

이 기록은 단일 실행 구성으로 변경하기 전의 결과다. 현재 실행과 이전 컨테이너 정리는 [빠른 실행](../README.md#빠른-실행)을 따른다.

기본 구성과 `docker compose --profile demo config -q`로 데모 구성의 유효성을 확인했다. 실제 실행은 기본 구성에서 진행했다.

[예제 승인 검사](../tests/example_approval.py)의 Compose 호출을 기본 포트 3000·8080과 전용 프로젝트에 연결했다. 기동 때마다 README의 상태 조회 두 건을 추가했다.

| 확인 절차 | 관찰 결과 |
|---|---|
| `unset COMPOSE_PROFILES` 후 `docker compose up --build --wait`와 `docker compose ps` | 상시 서비스 5개 모두 healthy, 서버 상태 UP, 화면을 통한 지점 API에서 서울·부산 조회 |
| Chromium에서 서울 긴급 예약 SAMPLE-1207 승인 검토 후 취소 | 승인 배정과 변경 안내 모두 0건 |
| 다시 승인하고 처리 이력과 재검사 확인 | 1209호 준비 완료, 배정·회수·발급·안내·재검증 이력 표시, 수동 재검사 완료 |
| `docker compose down` 후 같은 볼륨으로 재기동 | 1209호 준비 완료 유지, 기존 권한 회수와 새 권한 활성 확인, 승인과 변경 안내가 각각 1건 |

검사 후 전용 프로젝트와 볼륨을 정리했다. 실제 공급자 연동과 외부 배포·과제 제출은 수행하지 않았다. [운영 제약](limitations.md)에서 적용 범위를 확인할 수 있다.
