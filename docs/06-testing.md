# 06. 테스트

공고의 세 번째 업무가 테스트, 오류 분석, 품질 개선이다. 그래서 이 프로젝트는 계산의 정확성과 연계 데이터의 정합성을 자동으로 증명하는 데 테스트를 집중한다.

## 1. 원칙

- 불변 규칙(`INV-…`)마다 테스트가 최소 하나 있다. `@DisplayName`을 규칙 번호로 시작한다. 예: `@DisplayName("INV-P1 확정된 버전의 수치는 바꿀 수 없다")`.
- 계산 결과는 이 문서의 골든 값과 **문자열까지** 같아야 한다(`"0.7920"`, `"26379.03"`).
- 실패한 테스트를 지우거나 `@Disabled`로 끄지 않는다. 고칠 수 없으면 멈추고 보고한다.
- 테스트는 서로의 데이터에 의존하지 않는다. 각 테스트가 필요한 데이터를 직접 넣는다.
- 시간에 의존하는 코드는 고정된 `Clock`으로 테스트한다.

## 2. 층

| 층 | 대상 | 도구 | DB |
| --- | --- | --- | --- |
| 단위 | `shared`의 값 타입, `KpiCalculator`, `GreedyDeploymentOptimizer`, 검증 로직 | JUnit, AssertJ | 없음 |
| 모듈 통합 | 모듈 하나의 서비스와 SQL | `@ApplicationModuleTest`, Testcontainers | PostgreSQL |
| API | 엔드포인트, 권한, 오류 응답, 계약 일치 | `@SpringBootTest`, MockMvc, `spring-security-test` | PostgreSQL |
| 구조 | 모듈 의존 규칙 | `ApplicationModules.verify()` | 없음 |
| 마이그레이션 | 빈 DB에 Flyway 전체 적용, 엔터티 검증 | Testcontainers | PostgreSQL |

- 클래스 이름은 `…Tests`로 끝낸다. 구조 테스트는 `ModularityTests` 하나다.
- PostgreSQL 컨테이너는 `TestcontainersConfiguration`(`@TestConfiguration`, `@ServiceConnection`) 하나에서 만들고 모든 통합 테스트가 공유한다. 이미지는 `postgres:19`.
- Testcontainers 2에서는 클래스가 `org.testcontainers.postgresql.PostgreSQLContainer`이고 제네릭 인자가 없다.
- H2 같은 인메모리 DB로 대체하지 않는다. 스키마가 PostgreSQL 기능(트리거, `nulls not distinct`, `jsonb`)을 쓴다.
- 인증은 `SecurityMockMvcRequestPostProcessors.jwt()`로 scope를 넣는다. 엔드포인트마다 "scope가 있으면 통과, 없으면 `403`, 토큰이 없으면 `401`"을 확인한다. scope가 없으면 요청 형식이 틀려도 `403`이다(`docs/01-architecture.md` 7절의 권한 확인 순서). 구조 테스트 `ControllerAuthorizationTests`가 모든 요청 매핑 메서드에 `@PreAuthorize`가 있는지 확인한다.

### 테스트 도구 (`src/test/java/com/example/bpp/support`)

| 도구 | 쓰임 |
| --- | --- |
| `@IntegrationTest` | API·모듈 통합 테스트의 기본 구성. 기본 프로필과 HTTP 모드가 필요한 테스트만 `@DefaultProfileTest`(아래)를 쓴다. `@SpringBootTest` + MockMvc + `TestcontainersConfiguration` + `test` 프로필. 이것만 붙이면 컨텍스트 하나를 공유한다. `@MockitoBean`, `@TestPropertySource`, `@DirtiesContext`, 추가 `@Import`를 붙이지 않는다 |
| `ResetTestStateExtension` | `@IntegrationTest`가 등록. 테스트마다 업무 테이블과 Spring Batch 메타 테이블을 `TRUNCATE ... RESTART IDENTITY CASCADE`로 비우고(`account`, `flyway_schema_history` 제외) `TestClock`을 되돌리고, `test` 프로필의 파일 모드 수신 폴더(`build/test-inbox/<원천>`)를 비운다 |
| `TestClock` | 애플리케이션의 `Clock`을 대신한다. 기본 `2027-02-03T01:00:00Z`. `set`, `advance`로 옮긴다 |
| `TestJwts` | `scopes("bpp.read")`는 MockMvc 요청에 JWT를 넣는다. `bearer(sub, scope...)`는 `test` 프로필에서만 통하는 실제 서명 토큰 |
| `JobAwaiter` | 작업이 끝날 때까지 10ms 간격으로 확인한다(기본 10초 제한) |
| `OpenApiContract` | 응답 JSON과 계약 비교(5절) |
| `ProblemMatchers.problem(status, code)` | 오류 응답의 상태, `application/problem+json`, `type`, `code`, `Problem` 스키마를 한 번에 확인 |
| `LockWaits.awaitLockWait(jdbc, 문장 일부)` | 다른 세션이 그 문장을 실행하다 잠금을 기다릴 때까지 `pg_stat_activity`를 10ms 간격으로 확인한다(10초 제한). 경합 테스트가 순서를 정하는 유일한 수단이다 |
| `HeldTransaction.start(transactionManager, 작업)` | 작업을 다른 스레드의 트랜잭션에서 실행하고 커밋하지 않은 채 잠금을 쥐고 있는다. `commit()`으로 커밋하고, `close()`는 커밋하지 않았으면 되돌린다(실패한 테스트가 잠금을 남기지 않는다) |
| `@DefaultProfileTest` | 두 번째 공유 컨텍스트(아래). 기본 프로필, 모든 외부 시스템이 HTTP 모드 |
| `FakeExternalSystems` | `@DefaultProfileTest`의 외부 시스템. JDK 내장 `HttpServer` 하나가 루프백 주소의 빈 포트에서 발급자(`/issuer`), 원천(`/sources/<원천>`), 최적화 엔진(`/optimizer`)을 흉내 낸다. 받은 요청을 모두 기록하고(`requests`), 테스트가 응답을 정한다(`onSources`, `onOptimizer`). 테스트마다 기록과 응답을 비운다(원천은 빈 페이지, 최적화 엔진은 `500`) |
| `TestIssuer` | `FakeExternalSystems`가 내보내는 발급자. 실행마다 만든 RSA 키의 JWKS와 OpenID 디스커버리 문서를 주고, 그 키로 서명한 토큰(`token`)과 틀린 토큰(다른 키, 다른 `iss`, 만료)을 만든다. Nimbus와 Spring Security의 인코더만 쓴다 |

실패와 경합은 컨텍스트를 바꾸지 않고 DB에서 만든다(M5).

- 실패 주입: 테스트가 SQL로 삽입을 거부하는 트리거를 만들고 `finally`에서 반드시 지운다(`MonthEndCloseJobTests`). 테스트마다 비우는 것은 데이터뿐이라 스키마 객체를 남기면 다른 테스트가 깨진다.
- 경합: 테스트가 자기 연결에서 잠금을 잡거나 커밋하지 않은 줄을 넣고(또는 `HeldTransaction`으로 애플리케이션의 작업 하나를 커밋 직전에 붙잡고), `pg_stat_activity`에서 애플리케이션의 문장이 잠금을 기다리는 것을 확인한 뒤(`LockWaits`) 놓는다. 잠금은 `finally`(또는 `HeldTransaction.close()`)에서 되돌린다. 고정 길이로 잠자고 순서를 기대하지 않는다.
    - 계획 버전의 경합(`planning.PlanVersionConcurrencyTests`): 확정과 수치 입력, 복사와 삭제를 두 순서 모두. 한쪽을 `HeldTransaction`으로 붙잡고 다른 쪽을 API로 보낸다.
    - 적재의 동시 실행(INV-L2, `integration.LoadConcurrencyTests`): 테스트 연결이 `load_batch`를 `exclusive` 모드로 잠가 첫 적재 작업을 배치 행을 쓰기 직전에 붙잡는다. 그래서 작업이 둘째 요청보다 먼저 끝나는 일이 없다. 동시 요청은 스레드 둘이 `CyclicBarrier`로 같은 순간에 출발한다.
- `202`를 받은 테스트는 작업이 끝날 때까지 기다린다(`JobAwaiter`). 도는 작업이 다음 테스트의 `TRUNCATE`와 교착할 수 있다.
- 최적화 구현의 대체(M6): `@IntegrationTest` 컨텍스트의 최적화 모드는 `greedy` 하나다. 다른 해를 내는 구현이 필요한 테스트는 빈을 바꾸지 않고, `deployment`의 내부 진입점(`DeploymentService`의 패키지 전용 `startOptimization(…, DeploymentOptimizer)`)에 구현을 인자로 넘긴다. HTTP 구현은 `MockRestServiceServer`에 묶어 만든다(`integration.internal.adapter.TestHttpDeploymentOptimizers`).

### 두 번째 컨텍스트: 기본 프로필과 HTTP 모드 (`@DefaultProfileTest`)

`@IntegrationTest`의 컨텍스트는 `test` 프로필이고 원천은 파일 모드, 최적화는 `greedy`다. 그래서 운영에서 쓰는 두 가지, 즉 발급자 주소로 하는 JWT 검증(`docs/01-architecture.md` 7절)과 설정으로 켠 HTTP 어댑터의 전체 흐름(`docs/05-integration-batch.md` 3절, 6절)은 그 컨텍스트에서 확인할 수 없다. 둘을 컨텍스트 하나로 묶어 확인한다(2026-12-18 추가).

| 항목 | 값 |
| --- | --- |
| 프로필 | 없음(기본 = 운영) |
| JWT | Spring Boot의 `issuer-uri` 디코더. 발급자는 `TestIssuer` |
| 원천 | `ops`, `cargo`, `finance`는 `http`(기준 주소 `FakeExternalSystems`의 `/sources/<원천>`), `crm`, `market`은 `disabled` |
| 최적화 | `http`(기준 주소 `/optimizer`). 컨텍스트에 `HttpDeploymentOptimizer`만 있다 |
| 테스트가 따로 주는 속성 | OTLP 전송 끄기 셋(`management.otlp.metrics.export.enabled`, `management.tracing.export.enabled`, `management.logging.export.otlp.enabled`). 기본 프로필은 `localhost:4318`로 보내려 하기 때문이다 |
| 공유하는 것 | PostgreSQL 컨테이너, `TestSupportConfiguration`(시계, DB 정리, `JobAwaiter`, 스팬 기록), `ResetTestStateExtension` |

- 서버의 포트는 시작할 때 정해지므로 속성은 애너테이션이 아니라 `DefaultProfileTest.Initializer`(`ApplicationContextInitializer`)가 넣는다. 이 애너테이션만 붙인 클래스는 컨텍스트 하나를 공유한다. `@DirtiesContext`, `@TestPropertySource`, `@MockitoBean`, 추가 `@Import`를 붙이지 않는다.
- `TestSupportConfiguration`의 테스트용 `JwtDecoder`는 `test` 프로필에서만 만든다. 그래서 이 컨텍스트에서는 Spring Boot의 발급자 디코더가 그대로 쓰인다. 다른 테스트 도구는 두 컨텍스트가 같다.
- 두 컨텍스트가 같은 DB를 쓰므로 테스트는 서로의 데이터에 기대지 않는다(테스트마다 비운다). `202`를 받으면 `JobAwaiter`로 기다리는 규칙도 같다.
- HTTP 원천 어댑터는 5xx와 입출력 오류에 1, 2, 4초를 실제로 기다린다. 이 컨텍스트의 테스트는 원천의 실패를 4xx로만 만든다(5xx와 재시도는 `HttpSourceFeedClientTests`가 대기 없이 확인한다). 최적화 엔진은 다시 시도하지 않으므로 5xx도 쓴다.
- 테스트: `platform.internal.security.IssuerJwtTests`(발급자 토큰의 `200`, `403`, `401` 다섯 경우, 발급자 주소가 없으면 시작하지 않음), `integration.HttpSourceLoadFlowTests`(요청 경로와 `cursor`, 페이지 따라가기, INV-L6, 대사 실패, 4xx), `integration.HttpOptimizationFlowTests`(요청 본문, 저장과 `CAP_CEU`, INV-D1 위반, 4xx·5xx).
- "발급자 주소가 없으면 시작하지 않는다"는 이 컨텍스트가 아니라, 같은 DB에 접속하는 애플리케이션 전체를 `SpringApplicationBuilder`로 직접 띄워 확인한다. 이때 `src/test`의 클래스는 컴포넌트 스캔에서 뺀다(`TypeExcludeFilter`). 빼지 않으면 공유 컨테이너의 설정까지 읽히고, 시작에 실패한 컨텍스트가 닫히면서 컨테이너를 멈춘다.

컨텍스트는 모두 셋이다: `@IntegrationTest`, `@DefaultProfileTest`, `ApplicationContextTests`(실제 서버, `test` 프로필).

## 3. 골든 데이터

`src/test/resources/fixtures/golden-2027-01.sql`이다. 항로 2개, 2027년 1월, 계획 버전 `FY2027-BUDGET-V1`, 환율 KRW 0.0007과 EUR 1.1. 모든 이름과 수치는 가상이다.

같은 실적이 파일 모드 적재용으로도 있다: `src/test/resources/fixtures/inbox/<원천>/actuals/`.

적재 테스트는 이 픽스처를 직접 수신 폴더로 쓰지 않는다(처리한 파일이 `done/`으로 옮겨진다). `application-test.yaml`이 `ops`, `cargo`, `finance`를 파일 모드로 두고 수신 폴더를 `build/test-inbox/<원천>`에 고정하며, 테스트가 픽스처를 그 폴더로 복사한다(`integration.LoadTestData`). `market`과 `crm`은 `disabled`다(꺼진 원천의 응답을 `MARKET`으로 확인한다). 테스트마다 속성을 바꿔 컨텍스트를 늘리지 않는다.

| 파일 | 건수 | `valueTotal` |
| --- | --- | --- |
| `cargo/actuals/2027-02-02-cargo.jsonl` | 5 | 16843800 |
| `finance/actuals/2027-02-02-finance.jsonl` | 11 | 689350000 |
| `ops/actuals/2027-02-02-ops.jsonl` | 4 | 25212 |

아래 기대값은 스키마, 골든 데이터, `docs/sql/variance.sql`을 PostgreSQL 19.0에서 실행해 얻었다.

### 차이 (2027-01, `MONEY`는 USD)

| 항로 | 계정 | 계획 | 실적 | 차이 | 차이율 |
| --- | --- | --- | --- | --- | --- |
| KR-EU | `VOL_CEU` | 12000 | 11400 | −600 | −5.00 |
| KR-EU | `CAP_CEU` | 15000 | 15000 | 0 | 0.00 |
| KR-EU | `DAYS_VOYAGE` | 120 | 124 | 4 | 3.33 |
| KR-EU | `REV_FREIGHT` | 9600000.00 | 9348000.00 | −252000.00 | −2.63 |
| KR-EU | `COST_BUNKER` | 2100000.00 | 2250000.00 | 150000.00 | 7.14 |
| KR-EU | `COST_PORT` | 440000.00 | 451000.00 | 11000.00 | 2.50 |
| KR-EU | `COST_CANAL` | 500000.00 | 500000.00 | 0.00 | 0.00 |
| KR-EU | `COST_CARGO` | 490000.00 | 476000.00 | −14000.00 | −2.86 |
| KR-EU | `COST_CHARTER` | 2400000.00 | 2400000.00 | 0.00 | 0.00 |
| KR-NA | `VOL_CEU` | 8000 | 8400 | 400 | 5.00 |
| KR-NA | `CAP_CEU` | 10000 | 10000 | 0 | 0.00 |
| KR-NA | `DAYS_VOYAGE` | 90 | 88 | −2 | −2.22 |
| KR-NA | `REV_FREIGHT` | 7200000.00 | 7476000.00 | 276000.00 | 3.83 |
| KR-NA | `COST_BUNKER` | 1500000.00 | 1560000.00 | 60000.00 | 4.00 |
| KR-NA | `COST_PORT` | 300000.00 | 310000.00 | 10000.00 | 3.33 |
| KR-NA | `COST_CANAL` | 0.00 | 120000.00 | 120000.00 | `null` |
| KR-NA | `COST_CHARTER` | 1800000.00 | 1800000.00 | 0.00 | 0.00 |

이 데이터가 확인하는 것:

- 같은 (항로, 계정)의 여러 실적 줄을 합산한다. KR-EU `VOL_CEU`는 5900 + 5500.
- 줄 단위로 환산한 뒤 합산한다. KR-EU `COST_CARGO` 실적은 340,000,123 KRW → 238,000.09와 339,999,877 KRW → 237,999.91의 합 476,000.00.
- 계획에 없는 계정은 계획 0, 차이율 `null`. KR-NA `COST_CANAL`.
- 음수 차이율의 반올림. KR-EU `REV_FREIGHT`는 −2.625가 −2.63.

### 지표 (2027-01, 계획 / 실적)

| 지표 | 전체 | KR-EU | KR-NA |
| --- | --- | --- | --- |
| `UTILIZATION` | 0.8000 / 0.7920 | 0.8000 / 0.7600 | 0.8000 / 0.8400 |
| `NET_FREIGHT_PER_CEU` | 840.00 / 849.70 | 800.00 / 820.00 | 900.00 / 890.00 |
| `OPERATING_RESULT` | 7270000.00 / 6957000.00 | 3670000.00 / 3271000.00 | 3600000.00 / 3686000.00 |
| `RESULT_PER_DAY` | 34619.05 / 32816.04 | 30583.33 / 26379.03 | 40000.00 / 41886.36 |
| `TCE_PER_DAY` | 54619.05 / 52627.36 | 50583.33 / 45733.87 | 60000.00 / 62340.91 |
| `BUNKER_COST_PER_CEU` | 180.00 / 192.42 | 175.00 / 197.37 | 187.50 / 185.71 |

전체 지표는 항로별 지표의 평균이 아니라 계정 합계에서 다시 계산한 값이다(INV-K2).

### 단위 테스트용 작은 예시

| 대상 | 입력 | 기대값 |
| --- | --- | --- |
| 줄 단위 환산 | 1,000,007 KRW 세 줄, 환율 0.0007 | 2100.00 (합산 뒤 환산한 2100.01이 아님) |
| 음수 반올림 | −2.625를 소수 2자리로 | −2.63 |
| 0으로 나누기 | `CAP_CEU` 0, `VOL_CEU` 100 | `UTILIZATION`은 `null` |
| 항차 채산 | 수입 3,000,000, 연료 900톤 × 600, 항비 80,000, 운하 250,000, 용선료 1,200,000, 30일 | `result` 930000.00, `resultPerDay` 31000.00, `tcePerDay` 71000.00 |
| 멱등 upsert | 같은 `sourceKey`를 새 값, 오래된 시각, 같은 시각, 더 최신 시각 순으로 | 신규 반영, 건너뜀, 건너뜀, 덮어씀 |

### 배선 기준 휴리스틱 예시

2027년 4월(30일). DB 없이 문제 객체를 직접 만들어 테스트한다.

| 선박 | `capacityCeu` |
| --- | --- |
| 9000011 | 6000 |
| 9000012 | 5000 |

| 항로 | `roundVoyageDays` | 수요(CEU) | CEU당 공헌이익 |
| --- | --- | --- | --- |
| T1 | 30 | 9000 | 500.00 |
| T2 | 15 | 8000 | 300.00 |

기대 결과:

| 선박 | 항로 | 항차 수 | 공급 선복 |
| --- | --- | --- | --- |
| 9000011 | T1 | 1.00 | 6000 |
| 9000012 | T1 | 0.60 | 3000 |
| 9000012 | T2 | 0.80 | 4000 |

목적 함수 값은 5,700,000.00이다. T2의 수요 중 4,000 CEU는 채우지 못한다. 두 선박 모두 30일을 다 쓴다.

## 4. 규칙별 필수 테스트

| 규칙 | 확인할 것 | 층 |
| --- | --- | --- |
| INV-M1 | 잠긴 환율표 변경은 `409 fx-rate-set-locked` | API |
| INV-P1 | 확정 버전의 수치 변경, 버전 삭제는 `409`. DB 트리거도 직접 SQL로 확인 | API, 모듈 통합 |
| INV-P2~P5 | 회계연도 밖의 월, 중복, 통화 규칙, 음수는 `400`이고 아무것도 저장되지 않음 | API |
| INV-P6 | 확정 조건 세 가지를 각각 어긴 경우와 둘 이상 어긴 경우의 `errors` | API |
| INV-P7 | 확정 뒤 환율표가 `locked` | 모듈 통합 |
| INV-P8 | 복사한 버전의 수치와 배선 계획이 원본과 같고 상태는 `DRAFT` | 모듈 통합 |
| INV-A1, A6 | 멱등 upsert 네 경우와 삭제 | 모듈 통합 |
| INV-A2~A4 | 마감된 월, 모르는 참조, 통화 오류의 거부 사유 | 모듈 통합 |
| INV-K1, K2 | 0으로 나누기, 전체 범위 재계산 | 단위 |
| INV-V1, V2 | 연료 소모량 환산, 취소 항차 | API |
| INV-D1~D3 | 일수 초과 거부, 확정 버전 거부, `CAP_CEU` 재작성. INV-D2는 DB 트리거도 직접 SQL로 확인 | 모듈 통합 |
| INV-L1~L6 | 대사 실패 시 0건 반영, 동시 적재 거부, 배치 내 중복, 깨진 레코드, 재실행, 커서 | 모듈 통합 |
| INV-C1~C7 | 선행 조건 각각, 마감 중 적재 거부, 실패 시 월 재개방, 스냅샷 불변 | API, 모듈 통합 |

## 5. 계약 일치

`docs/openapi.yaml`과 실제 응답이 어긋나지 않게 한다. 외부 검증 라이브러리를 더하지 않고 테스트 도우미 하나를 만든다.

- `OpenApiContract.assertMatches(String json, String schemaName)`: yaml을 읽어(SnakeYAML은 이미 클래스패스에 있다) 응답 JSON이 그 스키마의 `required` 필드를 모두 갖고, `properties`에 없는 필드가 없고, `Decimal` 참조 필드가 문자열이며 패턴에 맞는지 확인한다.
- 배열 응답은 `assertMatchesArrayOf(json, schemaName)`, 계약에 인라인으로 적힌 응답(예: `listLoads`의 페이지 객체)은 `assertMatchesResponse(json, operationId, status)`로 확인한다. `$ref`, `allOf`, `oneOf`, 배열 항목, `enum`, `format`(`date`, `date-time`은 UTC만, `uuid`)을 따라간다.
- 엔드포인트마다 성공 응답 하나와 오류 응답 하나(`Problem`)에 대해 호출한다.
- yaml을 `src/test/resources`에 따로 두지 않는다. 빌드가 `docs/openapi.yaml`과 `docs/sql/`을 테스트 클래스패스의 `contract/` 아래로 복사한다(`build.gradle.kts`의 `processTestResources`).

## 6. 성능 확인

수치 목표를 미리 정하지 않는다. M4에서 측정하고 결과를 이 절에 기록한다.

- 실적 20만 줄(12개월 × 항로 20개)을 만들어 12개월 차이 조회를 실행한다.
- `explain (analyze, buffers)`로 `ix_actual_line_period`를 쓰는지 확인한다.
- 소요 시간과 실행 계획 요약을 아래 표에 적는다.

측정 방법(M4): `BPP_PERF=true ./gradlew test --tests "*VariancePerformanceTests"`. 환경 변수가 없으면 이 테스트는 건너뛴다(일상 빌드에 넣지 않는다). 테스트 컨테이너(`postgres:19`, 기본 설정)에 항로 20개, 2027년 12개월의 KRW·EUR 환율, 계획 2,400줄, 실적 200,000줄(월 × 항로 × 계정마다 약 83줄, 금액 줄은 USD·KRW·EUR를 돌아가며)을 넣고 `analyze`한 뒤, 애플리케이션의 차이 조회 문장(`VarianceRepository`)을 한 번 데운 뒤 5번 실행해 중앙값을 잰다. 같은 문장의 `explain (analyze, buffers)`와 시간을 `build/reports/performance/variance.txt`에 쓴다.

| 날짜 | 데이터 규모 | 조회 | 소요 시간 | 비고 |
| --- | --- | --- | --- | --- |
| 2026-12-18 | 실적 200,000줄(12개월 × 항로 20개 × 계정 10개), 계획 2,400줄 | 12개월, 전체 항로(결과 2,400줄) | 중앙값 59 ms(최소 57 ms). `explain analyze` 실행 75 ms | 조회 범위가 표 전체라 `actual_line`은 `Seq Scan`(3,212 블록, 모두 shared hit) 뒤 `HashAggregate`, 계획과 `Hash Full Join`. `ix_actual_line_period`는 쓰지 않는다. 모든 줄을 읽어야 하므로 플래너의 선택이 맞다 |
| 2026-12-18 | 같음 | 1개월, 전체 항로(결과 200줄) | 중앙값 6 ms. `explain analyze` 실행 7 ms | `ix_actual_line_period`의 `Bitmap Index Scan`(16,667줄) → `Bitmap Heap Scan`. 계획은 `uq_plan_line`의 `Bitmap Index Scan` |
| 2026-12-18 | 같음 | 12개월, 항로 하나(결과 120줄) | 중앙값 3 ms | 실행 계획은 기록하지 않음 |

측정 환경은 Apple M4 Pro, 메모리 64 GB, Docker의 `postgres:19`다. 인덱스를 더할 필요는 찾지 못했다. 범위가 표의 일부일 때는 `ix_actual_line_period`를 쓰고, 표 전체일 때는 순차 읽기가 더 싸다.
