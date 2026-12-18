# 07. 마일스톤

한 번에 한 마일스톤만 한다. 완료 조건을 모두 충족하고 `./gradlew build`가 통과한 뒤 다음으로 넘어간다. 각 마일스톤을 끝낼 때 만든 것, 테스트 수, 설계와 달라진 점을 보고한다.

| 마일스톤 | 내용 | 먼저 읽을 문서 |
| --- | --- | --- |
| M0 | 프로젝트 부트스트랩 | `01`, `03`, `adr/0002` |
| M1 | 공통 기반과 기준정보 | `01`, `02` 1~2절, `04` |
| M2 | 계획 버전과 수치 | `02` 3절, `04` |
| M3 | 연계와 실적 적재 | `05` 1~4절, `02` 4절 |
| M4 | 차이, 지표, 항차 채산 | `02` 5~6절, `03` 4절, `06` 3절 |
| M5 | 월 마감 | `02` 8절, `05` 5절 |
| M6 | 배선과 최적화 | `02` 7절, `05` 6절 |

문서 번호는 `docs/` 아래 파일 이름의 앞 두 자리다.

## M0. 프로젝트 부트스트랩

목표: 빈 애플리케이션이 Java 27과 Spring Boot 4.2.0에서 빌드되고, 스키마가 PostgreSQL에 적용되고, 모듈 경계가 검증된다.

작업:

1. Gradle 래퍼를 만든다: `gradle wrapper --gradle-version latest`. 그 뒤 `./gradlew --version`이 9.8.0 이상인지 확인한다.
2. 제공된 `build.gradle.kts`와 `settings.gradle.kts`로 빌드한다. 의존성 좌표가 해석되지 않으면 이름을 추측하지 말고 Spring Boot 4.2 참조 문서의 스타터 표에서 확인해 고친다.
3. `BppApplication`과 8개 모듈의 `package-info.java`를 만든다. 허용 의존은 `docs/01-architecture.md` 3절의 표와 같게 적는다.
4. `TestcontainersConfiguration`, `ModularityTests`, `FlywayMigrationTests`, `ApplicationContextTests`를 만든다.
5. `local` 프로필이 `compose.yaml`의 DB에 붙는지 확인한다.

완료 조건:

- [x] `./gradlew build`가 통과한다.
- [x] `./gradlew --version`의 Gradle이 9.8.0 이상이고, 컴파일에 쓰인 툴체인이 Java 27이다.
- [x] 소스와 빌드 스크립트 어디에도 `--enable-preview`가 없다.
- [x] `ModularityTests`가 8개 모듈을 찾고 `verify()`가 통과한다.
- [x] `FlywayMigrationTests`가 `postgres:19` 컨테이너에 `V1__baseline.sql`을 적용하고, 테이블 21개와 계정 10줄을 확인한다.
- [x] 요청이 가상 스레드에서 처리된다는 테스트가 있다(`Thread.currentThread().isVirtual()`).
- [x] `postgres:19`에서 이미지, JDBC 드라이버, Flyway 중 하나가 동작하지 않으면 조용히 바꾸지 않는다. 멈추고 보고한 뒤 `postgres:18`로 내리고 `docs/adr/0002-java-27-spring-boot-4-2.md`에 기록한다.

## M1. 공통 기반과 기준정보

목표: 모든 모듈이 쓰는 값 타입, 보안, 오류 응답, 작업 추적이 있고 기준정보를 API로 관리한다.

작업:

1. `shared`: `Money`, `Period`, `LineValue`, `IngestOutcome`, `DomainException` 계층.
2. `platform`: 리소스 서버 보안과 scope, Problem Details 변환, 소수의 문자열 직렬화, `Clock` 빈, `JobService`와 `GET /jobs/{jobId}`, `AuditLog`, 시작 시 `RUNNING` 작업 정리.
3. `masterdata`: 선박, 항로, 계정, 환율표, 환율, 연료 단가의 엔드포인트(`docs/04-api.md` 3절의 M1 줄).
4. 테스트 도우미 `OpenApiContract`(`docs/06-testing.md` 5절).

완료 조건:

- [x] `docs/04-api.md` 3절의 M1 엔드포인트가 모두 동작하고 계약 일치 테스트가 있다.
- [x] `Money`와 반올림 규칙의 단위 테스트가 `docs/06-testing.md`의 작은 예시(줄 단위 환산, 음수 반올림)를 포함한다.
- [x] 엔드포인트마다 `401`, `403`, 성공의 세 경우를 확인한다.
- [x] 오류 응답이 `application/problem+json`이고 `type`, `code`가 `docs/01-architecture.md` 8절과 같다.
- [x] INV-M1 테스트가 있다.
- [x] 이 마일스톤이 끝나면 `V1__baseline.sql`을 더 이상 고치지 않는다.

## M2. 계획 버전과 수치

목표: 계획 버전을 만들고, 수치를 넣고, 복사하고, 확정한다.

작업:

1. `planning`의 공개 API `PlanVersions`와 엔드포인트(M2 줄).
2. 수치 일괄 입력: upsert, `null` 삭제, 전부 아니면 전무, 최대 줄 수.
3. 복사와 확정. 확정은 환율표 잠금과 감사 로그를 같은 트랜잭션에서 한다.

완료 조건:

- [x] INV-P1부터 INV-P8까지 테스트가 있다. INV-P8의 배선 계획 복사는 M6에서 더한다.
- [x] INV-P1은 API 수준(`409`)과 DB 트리거 수준(직접 SQL, SQLSTATE `23514`)을 모두 확인한다.
- [x] 잘못된 줄이 하나 섞인 일괄 입력 뒤 DB의 줄 수가 그대로다.
- [x] 골든 데이터의 계획 수치를 API로 넣고 확정하는 시나리오 테스트가 있다.

## M3. 연계와 실적 적재

목표: 파일과 HTTP로 원천 데이터를 받아 대사하고, 항차와 실적으로 반영한다.

작업:

1. `V2__spring_batch_metadata.sql`을 추가한다(`docs/03-database.md` 6절의 방법대로).
2. `integration`: `SourceFeedClient` 포트, 파일 어댑터, HTTP 어댑터, 스테이징, 대사, 적재 잡, 커서.
3. 반영 API: `voyage.VoyageIngestion`, `performance.ActualIngestion`, `masterdata.FxRateIngestion`.
4. 엔드포인트(M3 줄): 적재 실행과 조회, 항차 조회.

완료 조건:

- [x] `src/test/resources/fixtures/inbox`의 세 파일을 파일 모드로 적재하면 `actual_line`이 20줄이고 세 배치가 모두 `APPLIED`다.
- [x] 같은 파일을 다시 적재하면 20건이 모두 `SKIPPED`이고 `actual_line`은 그대로다.
- [x] `.ctl.json`의 합계를 1만큼 바꾸면 배치가 `RECON_FAILED`이고 한 건도 반영되지 않는다.
- [x] INV-L1부터 INV-L6, INV-A1부터 INV-A6까지 테스트가 있다.
- [x] HTTP 어댑터는 가짜 서버(`MockRestServiceServer` 등 이미 있는 도구)로 성공, 5xx 재시도, 4xx 즉시 실패를 확인한다.
- [x] `integration` 모듈이 업무 테이블에 직접 쓰는 SQL이 없다.

## M4. 차이, 지표, 항차 채산

목표: 계획 대비 실적 차이와 지표, 항차 채산을 조회한다.

작업:

1. `performance`의 읽기 모델(`docs/sql/variance.sql` 기준)과 `KpiCalculator`.
2. `GET /performance/variance`, `GET /performance/kpis`. 이 단계에서는 열린 월만 다룬다.
3. `PUT /voyages/{id}/estimate`와 `GET /voyages/{id}/result`.

완료 조건:

- [x] 골든 데이터로 차이 17줄과 지표 18개(전체, KR-EU, KR-NA × 6)가 `docs/06-testing.md`의 값과 문자열까지 같다.
- [x] 환율이 없는 통화의 실적이 있으면 `422 fx-rate-missing`이다.
- [x] `KpiCalculator`는 Spring 없이 단위 테스트한다. INV-K1, INV-K2 포함.
- [x] 항차 채산 예시(`docs/06-testing.md`의 작은 예시)가 통과한다. INV-V1, INV-V2 포함.
- [x] `docs/06-testing.md` 6절의 성능 확인을 하고 표에 기록한다.

## M5. 월 마감

목표: 한 달을 마감하고 결과를 고정한다.

작업:

1. `POST /closings/{period}`와 `GET /closings/{period}`.
2. 선행 조건 검사, `CLOSING` 전환, 한 트랜잭션의 스냅샷 저장과 `CLOSED` 전환, 실패 시 월 재개방.
3. 마감된 월의 차이와 지표 조회를 스냅샷에서 읽도록 바꾼다.

완료 조건:

- [x] 골든 데이터로 2027-01을 마감하면 `close_variance` 17줄, `close_kpi` 18줄이 생기고 값이 골든 값과 같다.
- [x] 마감 뒤 같은 조회의 결과가 마감 전과 같다(출처만 스냅샷으로 바뀜).
- [x] 마감 뒤 2027-01 실적 적재는 `REJECTED`(`PERIOD_CLOSED`)다.
- [x] 스냅샷 저장 중 실패를 주입하면 스냅샷이 남지 않고 월이 다시 열린다.
- [x] INV-C1부터 INV-C7까지 테스트가 있다.

## M6. 배선과 최적화

목표: 배선 계획을 관리하고 최적화 계산을 실행한다.

작업:

1. `deployment`의 엔드포인트(M6 줄)와 `CAP_CEU` 재작성.
2. `DeploymentOptimizer` 포트, `GreedyDeploymentOptimizer`, `integration`의 `HttpDeploymentOptimizer`.
3. 버전 복사가 배선 계획도 복사하도록 넓힌다.

완료 조건:

- [x] 기준 휴리스틱이 `docs/06-testing.md`의 예시(배정 3줄, 목적 함수 5,700,000.00)를 낸다.
- [x] INV-D1부터 INV-D3까지 테스트가 있다.
- [x] HTTP 최적화 응답이 INV-D1을 어기면 저장하지 않고 작업이 `FAILED`다.
- [x] 최적화 작업이 끝나면 배선 계획과 `CAP_CEU` 수치가 함께 바뀌어 있다.
- [x] INV-P8 테스트가 배선 계획 복사를 포함한다.

## 마일스톤 밖에서 더한 것

위 작업 목록에 없던 것을 더하거나 고친 기록이다. 근거와 세부는 각 문서에 있다.

| 내용 | 문서 |
| --- | --- |
| 항구 조회와 등록(`GET /ports`, `POST /ports`) | `04` 3절 |
| 작업 실패 사유에 내부 정보를 넣지 않는 규칙 | `01` 5절 |
| 작업과 적재 배치의 스팬 | `01` 10절 |
| 권한 확인을 인자 변환과 검증보다 먼저 | `01` 7절 |
| 기준 휴리스틱이 공헌이익이 음수인 항로를 건너뜀 | `02` 7절 |
| 조회 범위를 양 끝 포함 최대 12개월로 | `04` 1절 |
| 확정 버전의 배선 계획을 막는 DB 트리거(`V4`) | `03` 3절과 6절, `adr/0003` |
| 선박과 항로의 활성 여부 변경(`PUT …/active`) | `04` 3절, `02` 2절 |
| 계획 수치 트리거의 수정 검사 보완(`V5`) | `03` 6절, `adr/0003` |
| 버전 복사와 삭제의 동시 실행 | `02` 3절 |
| 동시성, HTTP 모드, 기본 프로필의 테스트 | `06` 2절 |
