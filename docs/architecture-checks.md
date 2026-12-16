# Kotlin 백엔드의 DDD 및 계층 검사

백엔드 본 코드, 빌드 설정 또는 아키텍처 검사 도구가 바뀐 PR과 main 푸시에서 **Kotlin Harness and ArchUnit**을 실행한다. 로컬에서는 JDK 21, Bash, curl, unzip, shasum을 준비하고 저장소 루트에서 다음 명령을 실행한다.

```sh
bash tools/architecture/check.sh
```

검사 도구는 임시 디렉터리에 받아 SHA-256을 확인한다. 먼저 정상·위반 Kotlin 예제를 컴파일해 검사기 자체를 검증한다. 아직 backend/가 없으면 여기서 종료한다. backend/가 생기면 Gradle Wrapper로 `clean classes`를 실행한다. 컴파일 결과가 stayready 패키지의 StayReadyApplication과 StayReadyApplicationKt 두 클래스뿐이면 서버 진입점만 검사하고 도메인 미검증을 출력한다. 클래스가 하나라도 추가되면 도메인 클래스가 필요하다. 이 예외를 제외하고 래퍼나 소스 누락, 컴파일 오류, 도메인 클래스 부재 또는 규칙 위반은 실패로 처리한다.

## 2단계 설계와 3A 구현

초기 구성은 backend/ 단일 Gradle 모듈이다. backend/src/main/kotlin 아래 디렉터리와 패키지를 일치시킨다. 예를 들어 `stayready.rooms.domain.Room`에서 `stayready.rooms`가 컨텍스트다. 계층 이름은 아래 네 가지를 사용한다.

| 계층 | 책임 | 직접 의존을 금지하는 대상 |
|---|---|---|
| domain | Aggregate와 불변식, 도메인 정책 | application, infrastructure, interfaces, Spring, JPA, Hibernate |
| application | 유스케이스 조율과 포트 | infrastructure, interfaces |
| interfaces | 요청 변환과 응답 매핑 | infrastructure |
| infrastructure | 저장소 구현과 외부 연동 | interfaces |

ArchUnit은 컴파일된 운영 클래스의 의존성을 읽는다. 다른 컨텍스트의 domain 및 infrastructure 직접 접근과 컨텍스트 간 순환을 금지한다. 공개 application 계약이나 통합 이벤트를 사용한다. 네 계층에 속하지 않는 부트스트랩·공통 패키지는 컨텍스트 검사에서 제외되므로 리뷰에서 용도를 확인한다. 모듈을 분리하면 검사 대상 소스와 클래스 경로도 함께 확장한다.

## 소스 검사

[플레이북 Kotlin Harness](https://github.com/kyhsa93/backend-service-playbook/tree/08f93ab971d883608176016f3d692d068d460bb5/implementations/kotlin-springboot/harness/src)의 공통 코드와 규칙 8개를 [MIT 라이선스](../tools/architecture/harness/LICENSE)와 함께 포함했다.

- 파일명과 @Service, @Repository, @RestController 위치를 확인한다.
- 도메인의 Spring 어노테이션, JPA 의존과 로깅을 검사한다.
- private constructor 패턴으로 인식하는 Aggregate의 공개 setter와 application/query의 쓰기 Repository 참조를 검사한다.

소스 검사는 경로와 문자열 패턴을 사용한다. 결과가 실제 위반인지 해당 파일에서 확인한다. 특정 예제 패키지, 알림 테스트 파일명과 Outbox 구현을 전제로 하는 규칙은 포함하지 않았다.

## 독립 PR 리뷰

sr_reviewer는 변경된 시나리오를 기준으로 다음 질문을 검토하고 파일 위치와 판단 근거를 남긴다.

- 한 트랜잭션에서 반드시 지켜야 하는 불변식과 Aggregate 경계가 일치하는가? 다른 Aggregate를 객체 그래프로 묶지 않고 식별자로 참조하는가?
- 객실 변경 승인 시 중복 배정 방지 같은 정책을 도메인이 소유하는가? 컨트롤러나 저장소에 판단이 흩어지지 않았는가?
- 컨텍스트 사이에 내부 모델이 노출되는가? 공통 패키지를 통해 의존성 제한을 우회하지 않는가?
- 예약 변경과 외부 알림 사이의 실패, 중복 이벤트, 재시도 시 일관성을 테스트로 입증하는가?
- CI가 실제 운영 클래스를 검사했는가? 검사에서 제외된 패키지와 동적 의존성에 위험이 남았는가?
