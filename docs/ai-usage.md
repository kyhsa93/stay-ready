# AI를 활용한 개발과 검증

StayReady에서는 Codex를 사용해 요구사항을 테스트로 옮기고, 구현과 검토를 서로 다른 에이전트에 맡겼다. 작업 범위와 우선순위는 사용자 요청과 GitHub 이슈에 기록했다. 아래는 저장소에서 확인할 수 있는 사례다.

## 작업을 나누는 기준

| 단계 | 에이전트의 작업 | 판단 근거 |
|---|---|---|
| 설계 | 제품 담당이 사용자 행동과 금지할 결과를 정리하고 설계 담당이 API와 상태 전이를 대조한다. | [시나리오](scenarios.md), [설계](design.md) |
| 사전 검증 | QA가 실패를 재현하고 메인이 같은 명령을 다시 실행한다. | [예제 재검사 대기 기록](https://github.com/kyhsa93/stay-ready/issues/391) |
| 구현 | 공통 계약에 맞춰 서버·화면·모의 서비스를 분담한다. 메인은 작업 트리를 분리하고 Compose와 PR을 관리한다. | [기본 환경 연동 변경](https://github.com/kyhsa93/stay-ready/pull/399/files) |
| 리뷰와 병합 | 구현에 참여하지 않은 리뷰어가 변경 전체를 검토한다. 화면은 별도 리뷰어가 실제 렌더링을 확인한다. 수정 시 다시 검토하고 CI 통과 뒤 리뷰어가 병합한다. | [화면과 코드 검토 기록](https://github.com/kyhsa93/stay-ready/pull/400#pullrequestreview-6388671042), [절차](workflow.md) |

## 검토로 수정한 사례

### 재검사가 멈추는 문제와 검사 시점의 경합

기본 예제에서 재검사 접수는 성공했지만 처리기가 활성화되지 않아 결과가 대기 상태로 남았다. [모의 서비스 연결](https://github.com/kyhsa93/stay-ready/pull/399) 후 기존 분 단위 검사기도 동작해 양 지점의 관측 시각이 갱신됐다. 운영 만료 기준 120초를 유지하고 [125초 후의 상태](../tests/example_freshness.py)를 검사했다.

첫 회귀 검사는 수동 요청이 항상 완료된다고 가정했다. [리뷰어가 분 경계의 경합을 지적](https://github.com/kyhsa93/stay-ready/pull/402#pullrequestreview-6388800318)했다. 정기 검사가 시작되면 수동 결과가 대체될 수 있다. 검사 시작을 서버 시각의 5~40초로 조정하고 동일 키·조회 주소와 재기동 후 결과를 다시 검증했다. [재검토 기록](https://github.com/kyhsa93/stay-ready/pull/402#pullrequestreview-6388817548)

### 테스트 실패 로그의 모의 자격 노출 가능성

[CI 검토](https://github.com/kyhsa93/stay-ready/pull/397#pullrequestreview-6388619546)에서 프로세스 예외에 명령 인자가 포함될 수 있음을 발견했다. pytest의 예외 본문·요약·캡처 출력을 제한하고 합성 오류를 발생시켜 값이 출력되지 않는지 확인했다. [재검토 결과](https://github.com/kyhsa93/stay-ready/pull/397#pullrequestreview-6388766314)

## 검증의 경계

역할을 나눈 에이전트도 같은 요구사항을 잘못 해석할 수 있다. 따라서 화면 표시, HTTP 응답과 DB 기록을 함께 대조한다. 예를 들어 승인 뒤 [기존 권한 회수와 새 안내 건수](../tests/example_approval.py)를 확인한다. 모든 실습은 가상 데이터로 진행했다. 여기서 말하는 독립 리뷰는 별도 에이전트의 검토이며 사람의 운영 승인이나 실제 숙박 시설 검증을 의미하지 않는다.
