# 01. 아키텍처

배포 단위가 하나인 모듈러 모놀리스다. 계산은 한 애플리케이션 안에 두고, 외부 시스템과의 접점은 `integration` 모듈 한 곳으로 모은다. 결정 배경은 `docs/adr/0001-modular-monolith.md`에 있다.

## 1. 전체 구성

```mermaid
flowchart TB
    subgraph clients["소비자 (추정)"]
        ui["담당자용 웹 화면"]
        bi["BI·리포트 도구"]
    end
    subgraph bpp["shipping-bpp · Java 27, Spring Boot 4.2"]
        api["REST API · 인증과 권한"]
        planning["planning<br/>계획 버전과 수치"]
        deployment["deployment<br/>배선·선복 계획"]
        voyage["voyage<br/>항차와 예상 채산"]
        performance["performance<br/>실적, 차이, 지표, 월 마감"]
        masterdata["masterdata<br/>기준정보"]
        integration["integration<br/>어댑터, 스테이징, 대사"]
    end
    db[("PostgreSQL")]
    subgraph sources["연계 대상 (추정)"]
        ops["운항"]
        cargo["예약·화물"]
        fin["재무 AR·AP"]
        crm["CRM"]
        mkt["환율·연료가"]
        opt["최적화 엔진"]
    end
    ui --> api
    bi --> api
    api --> planning
    api --> deployment
    api --> voyage
    api --> performance
    api --> masterdata
    integration --> ops
    integration --> cargo
    integration --> fin
    integration --> crm
    integration --> mkt
    integration --> opt
    bpp --> db
```

## 2. 모듈

기준 패키지는 `com.example.bpp`다. 그 바로 아래 패키지 하나가 Spring Modulith 모듈 하나다.

| 모듈 | 책임 | 소유 테이블 |
| --- | --- | --- |
| `shared` | 값 타입(`Money`, 기간, 식별자), 공통 예외. Spring 의존 없음 | 없음 |
| `platform` | 보안 설정, 오류 응답, 작업(job) 추적, 감사 로그, 시계 | `job`, `audit_log` |
| `masterdata` | 선박, 항로, 항구, 계정, 환율표, 연료 단가 | `vessel`, `trade`, `port`, `account`, `fx_rate_set`, `fx_rate`, `fuel_price` |
| `planning` | 계획 버전과 수치, 버전 복사와 확정 | `plan_version`, `plan_line` |
| `voyage` | 항차, 항차 예상 채산 | `voyage`, `voyage_estimate_line` |
| `deployment` | 배선 계획, 최적화 포트와 기준 휴리스틱 | `deployment_assignment` |
| `performance` | 실적 수치, 계획 대비 차이, 지표, 항차 채산 결과, 월 마감 | `actual_line`, `period_close`, `close_variance`, `close_kpi` |
| `integration` | 원천 시스템 어댑터, 스테이징, 대사, 적재 작업, 최적화 HTTP 어댑터 | `load_batch`, `stg_record`, `feed_cursor` |

## 3. 허용 의존

```mermaid
flowchart BT
    platform --> shared
    masterdata --> platform
    planning --> masterdata
    voyage --> masterdata
    deployment --> planning
    performance --> planning
    performance --> voyage
    integration --> performance
    integration --> voyage
    integration --> deployment
    integration --> masterdata
```

그림은 직접 의존만 보여 준다. 허용 목록 전체는 아래 표이며, 각 모듈의 `package-info.java`에 `@ApplicationModule(allowedDependencies = {...})`로 똑같이 적는다.

| 모듈 | 의존할 수 있는 모듈 |
| --- | --- |
| `shared` | 없음 (`OPEN` 모듈) |
| `platform` | `shared` |
| `masterdata` | `shared`, `platform` |
| `planning` | `shared`, `platform`, `masterdata` |
| `voyage` | `shared`, `platform`, `masterdata` |
| `deployment` | `shared`, `platform`, `masterdata`, `planning` |
| `performance` | `shared`, `platform`, `masterdata`, `planning`, `voyage` |
| `integration` | `shared`, `platform`, `masterdata`, `voyage`, `deployment`, `performance` |

규칙:

- 업무 모듈은 `integration`을 모른다. 외부 호출이 필요하면 업무 모듈이 포트 인터페이스를 공개하고 `integration`이 구현한다. 예: `deployment.DeploymentOptimizer`.
    - 업무 모듈이 `integration`의 상태를 알아야 할 때도 같다. 월 마감의 INV-C4(진행 중이거나 대사에 실패한 적재 배치)는 `performance.CloseBlockingLoads`를 `integration`이 구현한다(`docs/05-integration-batch.md` 5절).
    - 업무 모듈 사이에서도 아래 모듈이 위 모듈의 일을 불러야 하면 같은 방식이다. 계획 버전 복사(INV-P8)는 배선 계획도 복사해야 하지만 `planning`은 `deployment`에 의존할 수 없다. 그래서 `planning`이 `planning.PlanVersionCopyParticipant`를 공개하고 `deployment`가 구현하며, `planning`은 복사와 같은 트랜잭션에서 등록된 구현을 모두 부른다(`docs/02-domain-model.md` 3절).
    - 포트의 구현이 설정으로 갈리면 한 컨텍스트에 구현 빈이 하나만 있게 한다. `deployment.DeploymentOptimizer`는 `bpp.deployment.optimizer.mode`가 `greedy`(기본값)면 `deployment`의 `GreedyDeploymentOptimizer`, `http`면 `integration`의 `HttpDeploymentOptimizer`만 빈으로 만든다(`@ConditionalOnProperty`).
- 순환 의존은 없다. `ModularityTests`가 `ApplicationModules.of(BppApplication.class).verify()`로 검증한다.
- 모듈 간 통신은 공개 API의 직접 호출만 쓴다. 애플리케이션 이벤트는 쓰지 않는다. 필요해지면 ADR을 먼저 쓴다.

## 4. 패키지 구조

```text
com.example.bpp
├── BppApplication.java
├── shared/                      값 타입만. 프레임워크 의존 없음
│   ├── Money.java
│   ├── Period.java              YearMonth 래퍼, DB에는 그 달 1일로 저장
│   ├── IngestOutcome.java       적재 결과 sealed 계층 (Applied, Skipped, Rejected)
│   └── DomainException.java     sealed 계층, 오류 코드 보유
├── platform/
│   ├── JobService.java          공개 API
│   ├── UserVisibleMessage.java  작업 실패 사유로 보여도 되는 예외의 표시 (5절)
│   ├── AuditLog.java            공개 API
│   ├── Savepoints.java          공개 API. 반영 API의 레코드별 savepoint (6절)
│   └── internal/                보안 설정, ProblemDetail 변환, 작업 실행기
├── planning/
│   ├── package-info.java        allowedDependencies 선언
│   ├── PlanVersions.java        공개 API (인터페이스)
│   ├── PlanVersionView.java     공개 DTO (record)
│   └── internal/
│       ├── domain/              엔터티, 도메인 서비스
│       ├── persistence/         리포지토리, SQL
│       └── web/                 컨트롤러, 요청·응답 record
└── (masterdata, voyage, deployment, performance, integration 도 같은 모양)
```

- 모듈 최상위 패키지의 타입만 다른 모듈에 공개된다. 공개 타입은 인터페이스와 `record`만 둔다. 엔터티는 공개하지 않는다.
- `internal/web`은 `internal/domain`과 공개 API만 호출한다. 컨트롤러가 리포지토리를 직접 부르지 않는다.
- 다른 모듈의 테이블을 직접 읽지 않는다. 예외는 `performance`의 읽기 모델뿐이며 범위는 `docs/03-database.md`에 적혀 있다.

## 5. 요청 처리와 동시성

- 웹 요청은 Spring MVC가 가상 스레드에서 처리한다(`spring.threads.virtual.enabled=true`).
- 서로 독립인 외부 호출은 `Executors.newVirtualThreadPerTaskExecutor()`로 동시에 보낸다. `CompletableFuture`와 스레드 풀 튜닝은 쓰지 않는다.
- 자체 컨텍스트 전달이 필요하면 `ThreadLocal` 대신 `ScopedValue`를 쓴다. Spring Security의 `SecurityContextHolder`는 그대로 쓴다.
- 오래 걸리는 작업(적재, 최적화, 월 마감)은 `JobService`로 실행한다. API는 `202 Accepted`와 작업 ID를 바로 돌려주고, 상태는 `GET /jobs/{jobId}`로 조회한다.
- 애플리케이션이 시작할 때 **각 소유 모듈이 자기 미완료 상태를 정리한다.** 앞 프로세스가 남긴 미완료 상태는 이어서 끝낼 주체가 없기 때문이다. 인스턴스가 하나라는 가정(`docs/05-integration-batch.md` 4절) 위에서, 정리는 웹 서버가 요청을 받고 스케줄이 돌기 전에 끝난다.

| 모듈 | 남은 상태 | 정리 | 규칙의 자리 |
| --- | --- | --- | --- |
| `platform` | `QUEUED` 또는 `RUNNING` 작업 | `FAILED`(사유 `interrupted by restart`), `finished_at`은 정리한 시각 | 이 절 |
| `integration` | `RECEIVING` 또는 `STAGED` 적재 배치 | `FAILED` | `docs/05-integration-batch.md` 4절 |
| `performance` | `CLOSING`인 `period_close` 줄 | 줄을 지워 그 달을 다시 연다 | `docs/05-integration-batch.md` 5절, `docs/02-domain-model.md` 8절 |

`platform`의 정리는 M1(`RUNNING`)과 M3(`QUEUED` 추가)에서, `integration`의 정리는 M3에서 적재 배치와 함께, `performance`의 정리는 M5에서 월 마감과 함께 구현한다.

### 작업의 실패 사유

작업이 `FAILED`로 끝나면 사유를 `job.error_message`에 저장하고 `GET /jobs/{jobId}`가 `errorMessage`로 돌려준다. `bpp.read`만 있으면 누구나 보므로, **사용자에게 보여도 되게 만든 메시지만** 넣는다. 8절의 `500`(`detail`을 비우고 스택 트레이스는 로그에만)과 같은 원칙이다. 예상하지 못한 예외의 원문에는 SQL 문장, 요청 주소, 원천의 응답 본문 같은 내부 정보가 들어 있을 수 있다.

작업 본문이 던진 예외 자체(맨 바깥 예외)만 보고 사유를 정한다. `cause`는 보지 않는다. 규칙은 `platform.UserVisibleMessage.describe(Throwable)` 한 곳에 있다.

| 던진 예외 | `errorMessage` |
| --- | --- |
| `shared.DomainException` | `errors`가 없으면 `detail`. `errors`가 있으면 `detail`(없으면 `code`) 뒤에 `: `와 항목들을 `; `로 이어 붙인다. 항목은 `pointer: message`, `pointer`가 없으면 `message`다. 항목은 앞에서 20개까지 쓰고 나머지는 `; and N more`로 줄인다. 예: `close-preconditions-failed: 2027-01: load batch 7 is still running; KR-EU: no confirmed plan` |
| `platform.UserVisibleMessage`를 구현한 예외 | 그 예외의 메시지. 비어 있으면 아래 줄과 같다 |
| 그 밖의 모든 예외와 오류 | `unexpected error (<예외 클래스의 단순 이름>), see the server log`. 예: `unexpected error (DataIntegrityViolationException), see the server log` |

- 어떤 경우든 작업 실행기가 작업 ID를 넣은 로그(`Job <type> <jobId> failed`)를 스택 트레이스 전체와 함께 `ERROR`로 남긴다. 원인은 로그에서 본다.
- `UserVisibleMessage`는 `platform`의 공개 인터페이스다. 예외 클래스가 구현하면 "이 메시지는 사용자에게 보여도 된다"는 표시가 된다. 메서드는 `Throwable`이 이미 가진 `getMessage()` 하나뿐이라 구현할 것이 없다. 공개 패키지에는 클래스를 둘 수 없으므로(4절) 각 모듈이 자기 `internal` 아래에 예외 클래스를 두고 구현한다.
- 표시한 예외의 메시지는 그 모듈이 직접 조립한다. 넣지 않는 것: URL과 호스트, 계정 정보, 커서와 토큰, 파일 경로, SQL, 원본 레코드와 응답 본문, **다른 예외의 메시지**(`e.getMessage()`를 이어 붙이지 않는다). 하위 예외는 `cause`로만 연결한다. 하위 예외를 사유에 반영해야 하면 그 예외에 `describe`를 다시 적용한다.
- M5, M6의 작업도 이 방법을 쓴다. 업무 규칙 위반(예: 마감 선행 조건)은 `DomainException`을 그대로 던진다. 그 밖에 사용자에게 알릴 실패(예: 최적화 엔진이 응답하지 않음, 응답이 INV-D1을 어김)는 모듈 안의 예외 클래스가 `UserVisibleMessage`를 구현하고, 메시지를 위 규칙대로 만든다(`Optimizer call failed after 1 attempt(s): 503 Service Unavailable`).
    - M6: 최적화 작업은 최적화 구현이 던진 예외를 감싸지 않고 그대로 던진다. 호출 실패와 응답 형식 오류는 `integration`의 예외(`UserVisibleMessage`)가, 해 검증 실패는 `deployment`의 예외(`Optimizer result rejected: …`, `docs/02-domain-model.md` 7절)가 사유를 만든다.
- 재시작 정리의 사유 `interrupted by restart`는 이 절의 규칙과 별개로 고정 문구다.

## 6. 트랜잭션

- 유스케이스 하나가 트랜잭션 하나다. 경계는 `internal/domain`의 애플리케이션 서비스에 `@Transactional`로 둔다.
- 조회 전용 서비스는 `@Transactional(readOnly = true)`.
- 적재는 500건 단위 청크마다 커밋한다. 한 건의 실패가 청크 전체를 되돌리지 않도록 건별 결과를 `stg_record`에 남긴다.
- 반영 API(`VoyageIngestion`, `ActualIngestion`, `FxRateIngestion`)는 호출자의 트랜잭션에 참여하고, 레코드 한 건을 그 트랜잭션의 **savepoint** 안에서 처리한다(`platform.Savepoints`). PostgreSQL은 문 하나가 실패하면 트랜잭션 전체를 중단시키므로, 한 건의 DB 오류가 같은 청크의 다른 레코드를 되돌리지 않게 하려는 것이다. 예상되는 거부는 DB 오류에 기대지 않고 사전 검사로 판정한다. 규칙은 `docs/05-integration-batch.md` 4절의 "반영 API".
    - Hibernate의 `JpaTransactionManager`는 `PROPAGATION_NESTED`를 지원하지 않는다(`HibernateJpaDialect`가 savepoint 관리자를 주지 않는다). 그래서 `Savepoints`는 트랜잭션에 묶인 JDBC 연결에서 직접 savepoint를 만든다. savepoint 안에서는 `JdbcClient`로만 쓴다. JPA 엔터티를 고치면 savepoint를 되돌려도 영속성 컨텍스트가 되돌아가지 않는다.
    - 반영 API의 공개 메서드에는 `@Transactional`을 붙이지 않는다. 참여 중인 트랜잭션 경계 밖으로 예외가 나가면 Spring이 호출자의 트랜잭션 전체를 rollback-only로 표시하기 때문이다.
- 낙관적 잠금: `row_version` 컬럼이 있는 엔터티는 `@Version`을 쓴다. 충돌은 `409 optimistic-lock`으로 응답한다.

## 7. 보안

OAuth2 리소스 서버다. JWT의 `scope` 클레임으로 권한을 판단한다.

| scope | 허용하는 동작 |
| --- | --- |
| `bpp.read` | 모든 `GET` |
| `bpp.masterdata.write` | 기준정보 생성과 변경 |
| `bpp.plan.write` | 계획 버전 생성과 삭제, 수치 입력, 항차 예상 채산 입력, 배선 계획 변경과 최적화 실행 |
| `bpp.plan.confirm` | 계획 버전 확정 |
| `bpp.close` | 월 마감 실행 |
| `bpp.integration` | 적재 실행 |

- 사용자 식별자는 JWT의 `sub`다. `created_by`, `updated_by`, `actor`에 이 값을 쓴다.
- 운영 프로필은 발급자 주소(`spring.security.oauth2.resourceserver.jwt.issuer-uri`)를 환경 변수(`SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUERURI`)로 받는다. 설정 파일에는 쓰지 않는다. 값이 없으면 애플리케이션이 시작하지 않는다(`JwtDecoder` 빈이 없어 보안 설정을 만들 수 없다). 값이 있으면 Spring Boot의 디코더가 처음 토큰을 검증할 때 그 주소의 OpenID 디스커버리 문서에서 JWKS 주소를 읽고, 서명·만료·`iss`를 검증한다. 둘 다 `platform.internal.security.IssuerJwtTests`가 기본 프로필에서 확인한다(`docs/06-testing.md` 2절).
- `local` 프로필은 환경 변수 `BPP_LOCAL_JWT_SECRET`(32바이트 이상)의 대칭 키(HS256)로 서명한 토큰을 검증한다. 토큰을 만드는 도구는 `src/test` 아래에만 둔다(`./gradlew -q localJwt --args='<sub> <scope>...'`).
- `test` 프로필은 테스트가 실행마다 만든 키로 검증한다. 보통은 `spring-security-test`의 `jwt()`로 인증을 넣는다.
- 컨트롤러는 행위자를 `Authentication#getName()`(JWT의 `sub`)으로 꺼내 서비스에 `String`으로 넘긴다.
- 인증 없이 열리는 경로는 `/actuator/health`뿐이다.

### 권한 확인의 순서

권한의 기준은 컨트롤러 메서드의 `@PreAuthorize` 하나다. scope를 URL 패턴 목록 같은 두 번째 표에 따로 적지 않는다. 그 애너테이션을 요청 처리의 두 곳에서 평가한다.

1. **인자 변환 전.** Spring MVC가 요청을 컨트롤러 메서드에 연결한 직후, 본문을 읽고 경로·쿼리 값을 변환하고 `@Valid`로 검증하기 **전에** `platform`의 `HandlerInterceptor`가 그 메서드의 `@PreAuthorize`를 평가한다. 평가 수단은 메서드 보안과 같은 Spring Security의 `PreAuthorizeAuthorizationManager`다. 거부하면 `403 forbidden`이고 `errors`가 없다.
2. **메서드 호출 때.** `@EnableMethodSecurity`의 메서드 보안이 그대로 다시 확인한다(두 번째 방어선).

그래서 scope가 없는 호출자는 본문이 깨졌거나 필드가 틀렸거나 경로·쿼리 값의 형식이 틀려도 `400`이 아니라 `403`을 받고, 검증 상세를 보지 못한다. 형식 검사(`400`)와 서비스의 검사 순서(`404`, `409`, `422`, 각 절의 "검사 순서")는 모두 권한 확인을 통과한 뒤에 돈다.

- 1의 평가는 인자가 아직 없을 때 하므로 표현식이 메서드 인자(`#id` 같은 변수)를 쓰면 안 된다. 이 프로젝트의 표현식은 모두 `hasAuthority('SCOPE_…')`이고, 구조 테스트(`ControllerAuthorizationTests`)가 모든 요청 매핑 메서드에 `@PreAuthorize`가 있고 표현식에 변수 참조가 없음을 확인한다.
- 요청을 메서드에 연결하기 전에 정해지는 응답은 권한 확인보다 앞선다: 토큰 없음·무효(`401`, 필터 체인), 없는 경로(`404`), 경로는 있으나 받지 않는 HTTP 메서드(`405`). 연결할 메서드가 없으므로 평가할 애너테이션도 없다. 컨트롤러가 `consumes`와 `produces`를 적지 않으므로 `415`(본문을 읽을 때)와 `406`(응답을 쓸 때)은 권한 확인 뒤에 정해진다.
- `@PreAuthorize`가 없는 핸들러(예: 테스트가 보안에서 제외한 경로, actuator)는 1에서 아무것도 하지 않는다.

## 8. 오류 응답

모든 오류는 RFC 9457 Problem Details(`application/problem+json`)로 응답한다. `type`은 `urn:bpp:problem:<code>` 형식이다.

| code | HTTP | 상황 |
| --- | --- | --- |
| `validation-failed` | 400 | 요청 형식이나 값이 잘못됨. `errors` 배열에 필드별 사유 |
| `unauthorized` | 401 | 토큰 없음 또는 무효 |
| `forbidden` | 403 | scope 부족 |
| `not-found` | 404 | 대상 없음. 없는 경로 포함 |
| `method-not-allowed` | 405 | 경로는 있으나 그 HTTP 메서드를 받지 않음. `Allow` 헤더 포함 |
| `not-acceptable` | 406 | `Accept`가 요구하는 형식으로 응답할 수 없음 |
| `plan-version-not-draft` | 409 | 확정된 버전을 바꾸려 함 |
| `period-closed` | 409 | 마감된 월을 바꾸거나 다시 마감하려 함 |
| `fx-rate-set-locked` | 409 | 잠긴 환율표를 바꾸려 함 |
| `load-in-progress` | 409 | 같은 원천과 피드의 적재가 이미 진행 중 |
| `optimistic-lock` | 409 | 동시 수정 충돌 |
| `unsupported-media-type` | 415 | 요청 본문의 `Content-Type`을 받지 않음 |
| `plan-version-not-confirmable` | 422 | 확정 조건 미충족. `errors`에 사유 |
| `fx-rate-missing` | 422 | 환산에 필요한 환율이 없음. `errors`에 통화와 월 |
| `close-preconditions-failed` | 422 | 월 마감 선행 조건 미충족 |
| `internal-error` | 500 | 예상하지 못한 오류. `detail`을 비우고 스택 트레이스는 로그에만 남김 |

도메인 예외는 `shared.DomainException`의 `sealed` 계층으로 두고, `platform`의 `@RestControllerAdvice` 한 곳에서 `switch` 패턴 매칭으로 변환한다.

- `405`, `406`, `415`, `500`은 Spring MVC가 직접 내는 상황이라 표에 따로 둔다. 업무 코드에서는 던지지 않는다.
- 메서드 보안(`@PreAuthorize`)의 거부도 `403 forbidden`이다. 인자 변환 전의 확인(7절)이 거부해도 같다. 필터 체인의 `401`, `403`도 같은 형식으로 응답하고 `WWW-Authenticate: Bearer …` 헤더를 붙인다.

## 9. 설정

| 속성 | 뜻 | 기본값 |
| --- | --- | --- |
| `bpp.plan.max-lines-per-request` | 수치 일괄 입력 한 번의 최대 줄 수 | `5000` |
| `bpp.integration.chunk-size` | 적재 청크 크기 | `500` |
| `bpp.integration.sources.<source>.mode` | `file`, `http`, `disabled` | `disabled` |
| `bpp.integration.sources.<source>.inbox-dir` | 파일 모드의 수신 폴더 | 없음 |
| `bpp.integration.sources.<source>.base-url` | HTTP 모드의 기준 주소 | 없음 |
| `bpp.integration.sources.<source>.cron` | 정기 적재의 cron 식(Spring 형식) | 없음(정기 실행 안 함) |
| `bpp.deployment.optimizer.mode` | `greedy`, `http` | `greedy` |
| `bpp.deployment.optimizer.base-url` | HTTP 모드의 기준 주소 | 없음 |

`<source>`는 `ops`, `cargo`, `finance`, `crm`, `market` 중 하나다. 속성은 `@ConfigurationProperties(prefix = "bpp")`가 붙은 `record` 하나로 받고 `@Validated`로 검증한다.

- `base-url`(원천과 최적화 엔진 모두)에 계정 정보(`user:password@`, `user@`)가 있으면 시작할 때 설정 검증이 거부한다. 비밀값은 설정 파일에 넣지 않는다는 규칙(`CLAUDE.md`)을 주소에도 적용하는 것이고, 주소가 예외 메시지와 로그에 실려 비밀값이 새는 길을 원천에서 막는다. 검증 오류에는 주소 값을 싣지 않는다. 원천이나 최적화 엔진이 인증을 요구하게 되면 환경 변수로 받는 별도 속성을 만든다.

프로필:

| 프로필 | 용도 | DB | 인증 |
| --- | --- | --- | --- |
| `local` | 개발자 PC | `compose.yaml`의 PostgreSQL | 대칭 키 JWT |
| `test` | 자동 테스트 | Testcontainers | `spring-security-test`의 가짜 JWT |
| (기본) | 운영 | 환경 변수로 받은 접속 정보 | 발급자 주소로 검증 |

## 10. 관측

- 상태 확인: `/actuator/health` (DB 연결 포함)
- 지표(Micrometer): `bpp.load.records`(태그 `source`, `feed`, `outcome`), `bpp.load.reconciliation.failures`, `bpp.job.duration`(태그 `type`, `status`), `bpp.close.duration`(태그 `status`)
- 추적: OpenTelemetry. 적재 배치 ID와 작업 ID를 스팬 속성과 로그 MDC에 넣는다. 스팬은 Spring Boot가 구성한 `OpenTelemetry` 빈에서 받은 `Tracer`(OpenTelemetry API)로 만든다. 계측 범위 이름은 모듈 이름(`com.example.bpp.platform`, `com.example.bpp.integration`)이다.

| 스팬 | 만드는 곳 | 범위 | 속성 |
| --- | --- | --- | --- |
| `bpp.job` | `platform`의 작업 실행기 | 작업 실행 한 번. 가상 스레드에서 시작해 작업 상태를 기록한 뒤 끝난다 | `bpp.job.id`(작업 ID), `bpp.job.type`(`JobType` 이름) |
| `bpp.load.batch` | `integration`의 적재 실행 | 적재 배치 하나. 배치 행을 만든 뒤 시작해 원천에 결과를 알린 뒤 끝난다. `bpp.job`의 하위 스팬 | `bpp.load.batch.id`(정수), `bpp.load.source`(`SourceSystem` 이름), `bpp.load.feed`(`Feed` 이름) |

- 속성에는 위 값만 넣는다. 페이로드, URL, 커서, 사용자 식별 정보(`requestedBy` 포함), 예외 메시지는 넣지 않는다.
- 실패: 작업 본문이 예외를 던지면 `bpp.job`의 상태를 `ERROR`로 두고 `error.type`에 예외 클래스의 전체 이름을 넣는다. 배치가 `FAILED`로 끝나거나 배치 처리 중 예외가 나가면 `bpp.load.batch`의 상태를 `ERROR`로 둔다(예외가 나간 경우에만 `error.type`). `RECON_FAILED`는 업무상 결과라 `ERROR`가 아니다. 상태 설명은 비우고 예외 이벤트(`recordException`)는 남기지 않는다. 예외 메시지에 내부 정보가 있을 수 있기 때문이다(5절 "작업의 실패 사유"). 원인은 같은 `traceId`의 로그에서 본다.
- 요청 추적과의 관계: 작업 실행기는 `submit`을 부른 스레드의 추적 컨텍스트(`io.opentelemetry.context.Context.current()`)를 작업 스레드로 넘긴다. 그래서 요청이 제출한 작업의 `bpp.job`은 그 요청의 추적에 들어가 같은 `traceId`를 쓴다. 부모는 제출 시점의 현재 스팬이고(웹 요청이면 Spring Security의 `secured request`), 그 위가 요청의 서버 스팬(`http post /api/v1/...`)이다. 작업은 비동기로 돌므로 보통 요청 스팬이 `bpp.job`보다 먼저 끝난다. 제출한 스레드에 현재 스팬이 없으면 `bpp.job`이 새 추적의 루트 스팬이다. 이를 위해 따로 만든 전달 장치는 없다. OpenTelemetry의 `Context.wrap(Runnable)` 한 번뿐이다.
- 로그: 작업 스레드에서는 `bpp.job`이나 `bpp.load.batch`가 현재 스팬이므로 로그의 `traceId`, `spanId`(MDC)가 그 스팬을 가리킨다. 로그 패턴은 `application.yaml`의 `logging.pattern.correlation`.
- 표본 추출: Spring Boot 기본값(`management.tracing.sampling.probability` = `0.1`, 부모 기반)을 바꾸지 않는다. 요청 스팬을 부모로 둔 작업은 부모의 결정을 따른다. `test` 프로필은 `1.0`이고, 테스트는 `SpanProcessor` 빈(`support.RecordingSpanProcessor`)으로 끝난 스팬을 본다. 전송(`management.tracing.export.enabled`)은 `test` 프로필에서 꺼져 있어도 스팬은 만들어진다.
- 감사 로그: 버전 확정, 버전 삭제, 월 마감, 적재 실행을 `audit_log`에 남긴다. 계획 버전은 `entity_type` `plan_version`, `action` `PLAN_VERSION_CONFIRMED`(`detail`: `code`, `fxRateSetId`)와 `PLAN_VERSION_DELETED`(`detail`: `code`)이고 변경과 같은 트랜잭션에서 쓴다. 적재는 `entity_type` `load_batch`, `action` `LOAD_BATCH_FINISHED`이고 형식은 `docs/05-integration-batch.md` 4절의 "기록". 월 마감은 `entity_type` `period_close`, `action` `PERIOD_CLOSED`, `entity_id` 월(`2027-01`)이고 `CLOSED` 전환과 같은 트랜잭션에서 쓴다(`detail`은 `docs/05-integration-batch.md` 5절).

## 11. 기술 기준선

| 항목 | 선택 | 비고 |
| --- | --- | --- |
| JDK | Java 27 | 2026-09-15 정식 출시. 비LTS. 프리뷰와 인큐베이터 기능은 쓰지 않음 |
| 프레임워크 | Spring Boot 4.2.0 | Java 17~27 지원, Spring Framework 7.1 |
| 모듈 검증 | Spring Modulith 2.2.0 | Spring Boot 4.2 대응 라인 |
| 빌드 | Gradle 9.8.0 이상, Kotlin DSL | 9.8.0부터 Java 27 지원 |
| DB | PostgreSQL 19 | 2026-11-19 출시. 스키마는 15 이상이면 동작 |
| 마이그레이션 | Flyway | 버전은 Spring Boot가 관리 |
| 테스트 | JUnit, Testcontainers 2 | 버전은 Spring Boot가 관리 |

결정 배경은 `docs/adr/0002-java-27-spring-boot-4-2.md`에 있다.
