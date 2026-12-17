# 운영자 승인 시연과 검증 기록

저장소 루트에서 Docker Compose v2와 Python 3.12 이상을 사용한다. 최초 실행은 이미지와 패키지를 내려받는다. 실제 숙박 시설 계정이나 외부 발송 서비스는 사용하지 않는다.

## 격리된 테스트에서 직접 승인하기

[고정 데모](../simulator/demo.md)의 기동 명령으로 시작한다. 서울 지점 예약 A의 정비 고장이 반영되면 객실 변경 확인을 연다. 1203호 권한이 회수돼도 승인 전에는 배정이 그대로인지 확인한다. 1205를 선택하고 승인 검토에서 두 객실을 대조한 뒤 승인한다. 진행 화면에 준비 완료가 나타나면 상세로 돌아가 입실 준비 재검사를 실행한다. 같은 안내를 다시 발송하지 않아야 한다.

테스트 종료는 같은 셸에서 `docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" down`으로 한다. 초기 상태가 필요하면 새 프로젝트 이름으로 시작한다. 기존 프로젝트의 특정 모드만 지울 때는 [초기화 범위와 사전 조건](../simulator/compose.md)을 먼저 확인한다.

## 정상 승인과 후보 선점을 연속 재현하기

새 체크아웃의 루트에서 실행한다. 아래 검사는 자동 생성기 대신 고장을 직접 주입해 선점 시점을 고정한다. 두 실행은 서로 다른 임시 프로젝트와 임의 포트를 사용하며 종료할 때 각자의 볼륨을 제거한다.

```sh
docker compose config -q
SIM_MODE=demo docker compose -f compose.yaml -f tests/compose.simulation.yaml -p sr-demo-config config -q
python3 -m venv .venv
. .venv/bin/activate
python -m pip install -r tests/operator_ui/requirements.txt
python -m playwright install chromium --only-shell
OPERATOR_CAPTURE=/tmp/stayready-demo-screen RUN_OPERATOR_BROWSER=1 python -B -m pytest -q tests/compose_browser.py -p no:cacheprovider
```

| 실제 앱 검사 | 브라우저에서 확인할 결과 | 가상 원장 |
|---|---|---|
| SC-02·30 정상 승인 | dialog → ready → rechecked, 승인과 재검사 각각 201 | 1205호 배정·권한·신규 안내가 각 1건으로 유지 |
| SC-03·06 후보 선점 | dialog-taken에서 R001이 1205호를 선점하면 승인 409, conflict에서 만료 안내 표시. A 취소 후 cancelled에서 대상 없음 표시 | A의 새 배정·권한·안내 모두 0건 |

각 화면 이름의 PNG와 ARIA가 지정한 경로에 남는다. 재실행 시 같은 이름의 파일을 덮어쓰므로 비교할 때는 새 경로를 지정한다.

## 검증 범위

- [통합 검사](../tests/compose_browser.py)는 Chromium에서 Next.js, 백엔드, 모의 API와 MySQL을 사용한다. 새 가상 환경에서 두 사례 모두 통과했다. 회수 미확인과 외부 접수 직후 응답 유실은 [HTTP 회귀 검사](../tests/README.md#실제-운영자-승인-통합-검증-300)에서 별도로 다룬다.
- [반응형·키보드 검사](https://github.com/kyhsa93/stay-ready/pull/370)와 [화면 비교](https://github.com/kyhsa93/stay-ready/pull/374)는 여섯 크기에서 수행했다. 위 두 통합 사례의 캡처 기준은 1280×720 브라우저다. 실제 화면 읽기 프로그램과 실기기 검증은 포함하지 않았다.
- [성능 측정](https://github.com/kyhsa93/stay-ready/pull/380)은 프로덕션 빌드와 가상 응답을 사용했다. 지점 진입 요청이 5건에서 3건으로 감소했다. 홈 성능은 60점과 74점의 경고가 있었고 최종 측정은 홈 99점, 목록 94점이었다. 접근성은 두 화면 모두 100점이었다. 운영 환경의 응답 시간은 추정할 수 없다.
- [예제 검사](frontend-checks.md)의 Storybook 빌드와 고정 예제는 구성 요소와 검사 도구의 동작을 확인한다. 실제 승인·안내 처리 건수는 위 통합 검사로 확인한다. [남은 이슈](https://github.com/kyhsa93/stay-ready/issues?q=is%3Aissue%20is%3Aopen)에서 최신 상태를 확인한다.
