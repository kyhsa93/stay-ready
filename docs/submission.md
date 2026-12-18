# 제출 전 점검 기록

2026-12-18에 [제품 커밋 e0aeb5b](https://github.com/kyhsa93/stay-ready/commit/e0aeb5b3745f7f4de810c362d2191524c02006b5)를 새 디렉터리에 복제해 확인했다. 가상 예약과 모의 API만 사용했고 호스트의 Docker 빌드 캐시는 유지했다.

## 실행과 예제 확인

[빠른 실행](../README.md#빠른-실행)에 따라 저장소 루트에서 실행한다. 기본 Compose 구성 하나로 예제가 준비된다.

```sh
docker compose up --build --wait
docker compose ps
```

빈 볼륨을 사용하는 별도 프로젝트에서 기동 후 `docker compose down`으로 종료하고 같은 볼륨으로 다시 기동했다. 두 번 모두 서비스 5개가 healthy 상태였고 프런트엔드를 통한 지점 조회가 HTTP 200을 반환했다. [예제 진단](../tools/examples.sql)에서 당일 예약 5건과 모의 원본 5건을 확인했다.

기존 볼륨은 최초 입실일과 처리 결과를 유지한다. 예제가 보이지 않거나 이미 승인했다면 [빠른 실행](../README.md#빠른-실행)의 새 프로젝트 절차로 기존 데이터를 보존하면서 시연할 수 있다.

## 객실 변경 시연

[시연 순서](demo.md)의 서울 긴급 예약 **SAMPLE-1207**을 별도 프로젝트에서 Chromium으로 확인했다. [예제 승인 검사](../tests/example_approval.py)는 SC-02·11·30을 검증한다.

| 확인 절차 | 관찰 결과 |
|---|---|
| 1207호에서 추천 객실 1209호로 변경 검토 후 취소 | 승인 조회 HTTP 404, 승인에 따른 배정과 변경 안내 각각 0건 |
| 다시 검토하고 승인 | 준비 완료 표시, 처리 이력에 배정·회수·발급·안내·재검증 표시 |
| 입실 준비 재검사 | 재검사 완료 표시, 기존 권한 회수와 새 권한 활성 확인 |
| 종료 후 같은 볼륨으로 재기동 | 승인 조회 HTTP 200, 1209호 준비 완료 유지, 승인과 변경 안내 각각 1건 |

검사 후 임시 프로젝트와 해당 볼륨만 정리했다.

## 검증 근거와 범위

- [제품 커밋의 CI](https://github.com/kyhsa93/stay-ready/commit/e0aeb5b3745f7f4de810c362d2191524c02006b5/checks) 9개 워크플로가 통과했다. [백엔드 빌드와 테스트](https://github.com/kyhsa93/stay-ready/actions/runs/50179874063)와 [Compose 통합 검사](https://github.com/kyhsa93/stay-ready/actions/runs/50179873939)를 포함한다.
- [운영 화면](screens/README.md) PNG 4장의 너비는 모두 1280px였다. 제출 문서의 로컬 링크와 Wiki 문서 경로를 대조하고 셸 명령 블록은 `bash -n`으로 확인했다. 일반 외부 URL은 자동 검사에서 제외했다.
- [검증 보고서](verification.md), [인수 결과](acceptance.md), [성능 측정](https://github.com/kyhsa93/stay-ready/wiki/Performance), [운영 제약](limitations.md)에 세부 근거와 한계를 정리했다. 실제 공급자 연동, 외부 배포와 과제 제출은 수행하지 않았다.
