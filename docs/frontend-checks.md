# Next.js 품질 검사

Node.js 24에서 frontend/로 이동해 `npm ci`를 실행한다. PR과 main 푸시에서 프론트엔드나 화면 예시가 변경되면 Frontend quality의 11개 작업을 실행한다. API 타입 검사는 계약, 생성 코드, 관련 스크립트, 패키지 설정 또는 계약 예시 변경 시 Frontend API contracts에서 별도로 실행한다. 앱이 없으면 CI가 tools/frontend-smoke의 예시를 임시 체크아웃에 복사한다. 예시 통과는 제품 기능의 검증 근거가 될 수 없다. 실제 앱은 frontend/src/app에 구현하고 실제 테스트를 함께 제출한다.

| 작업 | 실행 명령 | 확인 사항 |
|---|---|---|
| lint | `npm run lint`, `npm run format` | Next.js Core Web Vitals, TypeScript, UI에서 직접 fetch 사용, Prettier |
| typecheck | `npm run typecheck` | 라우트 타입 생성과 엄격한 TypeScript 검사 |
| architecture | `npm run architecture` | Steiger와 dependency-cruiser로 공개 API, 계층 방향, 순환·미해결 import 검사 |
| unused | `npm run unused` | Knip으로 미사용 파일, 내보내기 및 의존성 검사 |
| test | `npm test` | Vitest, React Testing Library, MSW로 화면 상태와 API 실패 검증 |
| api-contract | `npm run api:check` | 계약과 생성된 타입 비교, 삭제한 명세의 잔여 타입 검출 |
| build | `npm run build` | Next.js 프로덕션 빌드 |
| e2e | `npm run e2e` | Chromium에서 운영자 시나리오 재현 |
| accessibility | `npm run accessibility` | Playwright와 axe-core로 화면 상태별 접근성 검사 |
| lighthouse | `npm run lighthouse` | 첫 화면 성능 80점, 접근성 90점 미만 경고 |
| ui | `npm run ui` | 화면 비교, 레이아웃, 반응형, ARIA 검사 |
| storybook:build | `npm run storybook:build` | 스토리 빌드 |

[기준 이미지 관리와 독립 UI 리뷰](ui-review.md)를 따른다.

## 설계와 테스트

- 2단계에서 app → widgets → features → entities → shared 순서로 의존성을 제한한다. 같은 계층의 독립 기능은 공개 API를 통해 상위 계층에서 조합한다. 클라이언트에서 서버 전용 코드를 참조하지 않는다.
- 계약 변경 시 `npm run api:generate`로 contracts/의 OpenAPI 타입을 src/shared/api/generated/에 생성하고 함께 커밋한다. 같은 상대 경로에서 확장자만 다른 명세는 이름을 구분한다. 삭제한 계약의 생성물은 확인 후 제거한다. shared/api에서 openapi-fetch와 Zod로 요청 타입과 외부 응답을 검증한다. CI의 yaml 패키지는 저장소 공통 계약 탐색기가 사용한다.
- 2T에서 tests/에 시나리오별 입력, 단언과 재현 절차를 준비한다. 3B에서 같은 조건을 src/ 아래 *.test.ts(x)와 e2e/ 아래 *.spec.ts에 연결한다. 접근성은 *.a11y.spec.ts로 분리한다. 모의 응답으로 정상, 빈 목록, 승인 경합, 재조회, 통신 오류를 확인한다. 실제 통합 검증은 4~5단계에서 수행한다.
- 로컬 브라우저 검사 전 `npx playwright install chromium`과 `npm run build`를 실행한다. Lighthouse는 Chrome이 필요하다. CI 보고서는 5일 보관한다. 실제 운영 화면이 확정되면 성능 기준과 스크린샷 기준 이미지를 정하고 Playwright의 toHaveScreenshot으로 회귀를 확인한다.
- 독립 리뷰는 서버와 클라이언트의 경계, 준비 상태 판정 중복, 키보드 조작과 오류 복구를 확인한다. 실제 페이지와 예시 실행을 구분하고 자동 검사로 확인할 수 없는 항목은 별도로 보고한다.
