# shipping-bpp

해운 사업계획·성과관리(Business Planning & Performance) 백엔드다. 항로와 월 단위의 계획을 버전으로 관리하고, 원천 시스템에서 받은 실적과 대조해 차이와 지표를 계산하고, 월 마감 때 결과를 고정한다. 화면은 없고 REST API와 배치만 있다.

<!-- 사람용 메모: 이 파일은 200줄 미만으로 유지한다. 경로별 세부 규칙은 .claude/rules/, 설계는 docs/ 에 둔다.
     설계 문서를 import 문법으로 가져오지 않는다. 가져오면 매 세션의 컨텍스트에 전부 실린다. -->

## 전제

- 채용 공고 한 건을 근거로 예측한 **가상의 시스템**이다. 실제 회사의 시스템, 데이터, API와 무관하다. 실제 회사명, 로고, 실데이터를 코드와 문서에 넣지 않는다.
- 원천 시스템과 최적화 엔진의 실제 API는 알 수 없다. `docs/05-integration-batch.md`의 표준 수신 계약과 포트에 맞춰 만들고, 실제 API를 추측해서 만들지 않는다.
- 가정으로 정한 것(회계연도 = 역년, 보고 통화 USD, 지표 정의)은 `docs/00-context.md`에 있다. 바꾸려면 문서를 먼저 고친다.

## 기술 기준선

| 항목 | 버전 |
| --- | --- |
| Java | 27 (Gradle 툴체인) |
| Spring Boot | 4.2.0 (Spring Framework 7.1) |
| Spring Modulith | 2.2.0 |
| Gradle | 9.8.0 이상, Kotlin DSL |
| DB | PostgreSQL 19, Flyway |

- 프리뷰와 인큐베이터 기능을 쓰지 않는다. `--enable-preview` 금지. Structured Concurrency, Lazy Constants, 원시 타입 패턴, Vector API는 Java 27에서도 정식이 아니다.
- 버전은 `build.gradle.kts`에서만 정한다. Spring Boot가 관리하는 라이브러리에는 버전을 쓰지 않는다.
- Spring Boot 4에서 이름이 바뀐 것을 예전 이름으로 쓰지 않는다:
    - 스타터: `spring-boot-starter-webmvc`, `spring-boot-starter-security-oauth2-resource-server`, `spring-boot-starter-flyway`, `spring-boot-starter-restclient`. 테스트 스타터는 기술별로 따로 있다(`spring-boot-starter-webmvc-test` 등).
    - Jackson 3: 패키지가 `tools.jackson`이다.
    - Testcontainers 2: 아티팩트는 `testcontainers-postgresql`, 클래스는 `org.testcontainers.postgresql.PostgreSQLContainer`(제네릭 없음).
- 의존성 좌표나 API가 해석되지 않으면 이름을 추측해 바꾸지 않는다. 해당 버전의 공식 참조 문서에서 확인한다. 확인할 수 없으면 멈추고 묻는다.
- 기준선의 배경과 대안은 `docs/adr/0002-java-27-spring-boot-4-2.md`.

## 명령

| 목적 | 명령 |
| --- | --- |
| 빌드와 전체 검증 | `./gradlew build` |
| 테스트 전체 | `./gradlew test` |
| 모듈 하나의 테스트 | `./gradlew test --tests "com.example.bpp.planning.*"` |
| 모듈 경계 검증 | `./gradlew test --tests "*ModularityTests"` |
| 로컬 DB | `docker compose up -d db` |
| 로컬 실행 | `./gradlew bootRun --args='--spring.profiles.active=local'` |

통합 테스트는 Testcontainers를 쓴다. Docker가 실행 중이어야 한다.

## 작업 방식

1. 작업은 `docs/07-milestones.md`의 순서를 따른다. 한 번에 한 마일스톤만 하고, 완료 조건을 모두 충족한 뒤 다음으로 넘어간다. `/milestone M2`처럼 실행할 수 있다.
2. 코드를 쓰기 전에 아래 표의 문서를 읽는다.
3. 설계와 다르게 만들어야 하면 멈추고 이유를 설명한다. 승인되면 문서를 먼저 고친다(구조적 결정이면 `docs/adr/`에 ADR 추가). 문서와 코드가 어긋난 채로 두지 않는다.
4. `./gradlew build`가 통과한 뒤에만 완료라고 보고한다. 보고에는 만든 것, 테스트 수, 설계와 달라진 점을 적는다.
5. 실패한 테스트를 지우거나 `@Disabled`로 끄지 않는다. 고칠 수 없으면 멈추고 보고한다.
6. 커밋은 요청받았을 때만 한다. 메시지는 영어, Conventional Commits 형식.

| 하려는 일 | 먼저 읽을 문서 |
| --- | --- |
| 용어, 범위, 가정 확인 | `docs/00-context.md` |
| 모듈, 패키지, 보안, 오류 응답, 설정 | `docs/01-architecture.md` |
| 엔터티, 불변 규칙, 계산식 | `docs/02-domain-model.md` |
| 테이블, 마이그레이션, 집계 SQL | `docs/03-database.md`, `docs/sql/` |
| 컨트롤러, 요청과 응답 | `docs/04-api.md`, `docs/openapi.yaml` |
| 연계, 적재, 월 마감, 최적화 연계 | `docs/05-integration-batch.md` |
| 테스트, 골든 값 | `docs/06-testing.md` |

## 아키텍처 규칙

- 모듈러 모놀리스다. `com.example.bpp` 바로 아래 패키지 하나가 모듈 하나다: `shared`, `platform`, `masterdata`, `planning`, `voyage`, `deployment`, `performance`, `integration`.
- 모듈 최상위 패키지의 타입만 다른 모듈이 쓸 수 있고, 거기에는 인터페이스와 `record`만 둔다. 나머지는 `internal` 아래에 둔다.
- 허용 의존은 `docs/01-architecture.md` 3절의 표와 같다. 표에 없는 의존을 더하지 않는다.
- `integration`은 업무 모듈을 호출한다. 업무 모듈은 `integration`을 모른다.
- 다른 모듈의 테이블을 직접 읽거나 쓰지 않는다. 유일한 예외는 `performance`의 읽기 전용 집계 SQL이며 범위는 `docs/03-database.md` 4절에 있다.
- 외부 시스템 호출은 `integration` 모듈의 어댑터에만 둔다.
- 모듈 간 통신은 공개 API의 직접 호출이다. 애플리케이션 이벤트를 쓰지 않는다.

## 어기면 버그인 규칙

- `CONFIRMED` 계획 버전과 그 수치는 수정하거나 삭제하지 않는다. 고치는 방법은 복사해서 새 버전을 만드는 것뿐이다.
- 마감 중이거나 마감된 월의 실적과 스냅샷은 바꾸지 않는다. 늦게 온 실적은 거부하고 사유를 남긴다.
- 금액, 수량, 환율에 `float`와 `double`을 쓰지 않는다. `BigDecimal`과 `Money`만 쓴다. 반올림은 `HALF_UP`.
- USD 환산은 줄 하나씩 소수 2자리로 만든 뒤 합산한다. 합산한 뒤 환산하지 않는다.
- 실적 적재는 멱등이다. 원천 키가 같으면 원천의 수정 시각이 더 최신일 때만 덮어쓴다.
- 대사가 맞지 않은 배치는 한 건도 반영하지 않는다.
- 0으로 나누는 지표는 예외가 아니라 `null`이다.
- 지표는 계정 합계에서 계산한다. 비율의 평균을 내지 않는다.
- 계산 결과는 `docs/06-testing.md`의 골든 값과 문자열까지 같아야 한다.

불변 규칙의 전체 목록(`INV-…`)은 `docs/02-domain-model.md`와 `docs/05-integration-batch.md`에 있다. 규칙마다 테스트가 있어야 한다.

## 코드 규칙

- DTO, 값 객체, 설정 속성은 `record`. 닫힌 분류는 `sealed interface`와 `switch` 패턴 매칭으로, `default` 분기 없이.
- 생성자 주입만 쓴다. Lombok을 쓰지 않는다.
- 현재 시각은 주입받은 `Clock`에서 얻는다. `Instant.now()`를 인자 없이 부르지 않는다.
- 서로 독립인 외부 호출의 병렬화는 `Executors.newVirtualThreadPerTaskExecutor()`로 한다.
- 식별자, 코드 주석, 로그, 커밋 메시지는 영어. 문서와 대화는 한국어. 용어 대응은 `docs/00-context.md`의 표를 따른다.

## 하지 말 것

- `docs/openapi.yaml`과 다른 요청이나 응답을 만들지 않는다. 계약을 바꾸려면 yaml을 먼저 고친다.
- M1이 끝난 뒤에는 적용된 Flyway 파일을 고치지 않는다. 새 번호의 파일을 추가한다.
- Spring Batch의 메타 테이블을 손으로 쓰지 않는다. 방법은 `docs/03-database.md` 6절.
- 라이브러리를 임의로 더하지 않는다. 필요하면 이유와 대안을 먼저 제시한다.
- 통합 테스트의 DB를 H2 같은 인메모리 DB로 바꾸지 않는다.
- 비밀값을 코드와 설정 파일에 넣지 않는다. 환경 변수로만 받는다. `compose.yaml`의 로컬 DB 기본 비밀번호만 예외다.
- `.env` 파일을 읽지 않는다.
