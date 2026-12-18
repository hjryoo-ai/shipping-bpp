# 03. 데이터베이스

스키마의 기준은 `src/main/resources/db/migration`의 마이그레이션이다. 업무 테이블은 `V1__baseline.sql`, Spring Batch 메타 테이블은 `V2__spring_batch_metadata.sql`, 적재 배치의 동시 실행 방지 인덱스는 `V3__load_batch_single_active.sql`, 확정된 버전의 배선 계획을 지키는 트리거는 `V4__deployment_assignment_guard.sql`, 계획 수치 트리거 함수의 보완은 `V5__plan_line_guard_old_version.sql`에 있다. 이 문서는 그 파일을 읽는 방법과 지켜야 할 규칙을 설명한다. 둘이 어긋나면 SQL 파일이 맞고 이 문서를 고친다.

`V1__baseline.sql`, 골든 데이터, 기준 SQL 두 개는 PostgreSQL 19.0 엔진(PGlite, 인프로세스 빌드)에서 실행해 확인했다. 서버로 띄운 PostgreSQL 19.0(`postgres:19` 이미지)에서도 M0에서 Flyway 적용을 확인했다(`FlywayMigrationTests`).

## 1. 규칙

- 테이블마다 소유 모듈이 하나다. 소유 모듈만 그 테이블에 쓴다.
- 시각은 `timestamptz`, 값은 UTC로 쓴다.
- 월(`period`)은 그 달 1일의 `date`다. `check (extract(day from period) = 1)`이 강제한다.
- 측정값은 `numeric(19,4)`의 `value` 컬럼에 둔다. `currency`는 계정 단위가 `MONEY`일 때만 값이 있다.
- 상태와 분류는 `varchar` + `check`로 둔다. DB enum 타입은 쓰지 않는다.
- 기본 키는 `bigint generated always as identity`다. 예외는 `job.id`(`uuid`)와 자연 키를 쓰는 테이블이다.
- 모듈 경계를 넘는 외래 키는 기준정보(`vessel`, `trade`, `port`, `account`, `fx_rate_set`), `plan_version`, `voyage`, `job`을 가리키는 것만 둔다. `actual_line.load_batch_id`는 외래 키가 아니라 참조 번호다.

## 2. 테이블

| 모듈 | 테이블 | 한 줄의 뜻 | 유일 조건 |
| --- | --- | --- | --- |
| platform | `job` | 비동기 작업 하나 | `id` |
| platform | `audit_log` | 감사 기록 하나 | `id` |
| masterdata | `vessel` | 선박 | `imo_number` |
| masterdata | `trade` | 항로 | `code` |
| masterdata | `port` | 항구 | `unlocode` |
| masterdata | `account` | 계정. 10줄 고정 | `code` |
| masterdata | `fx_rate_set` | 환율표 | `code` |
| masterdata | `fx_rate` | 환율표의 월·통화별 환율 | (`fx_rate_set_id`, `period`, `currency`) |
| masterdata | `fuel_price` | 월·등급별 연료 단가 | (`period`, `fuel_grade`) |
| planning | `plan_version` | 계획 버전 | `code` |
| planning | `plan_line` | 계획 수치 | (`plan_version_id`, `period`, `trade_id`, `account_id`) |
| voyage | `voyage` | 항차 | `voyage_no`, (`source_system`, `source_key`) |
| voyage | `voyage_estimate_line` | 항차 예상 채산의 계정별 값 | (`voyage_id`, `account_id`) |
| deployment | `deployment_assignment` | 배선 계획 한 줄 | (`plan_version_id`, `period`, `vessel_id`, `trade_id`) |
| performance | `actual_line` | 실적 수치 | (`source_system`, `source_key`) |
| performance | `period_close` | 월 마감 상태. 줄이 없으면 열린 월 | `period` |
| performance | `close_variance` | 마감 때 고정한 계획·실적 값 | (`period`, `plan_version_id`, `trade_id`, `account_id`) |
| performance | `close_kpi` | 마감 때 고정한 지표. `trade_id`가 `null`이면 전체 | (`period`, `plan_version_id`, `trade_id`, `kpi_code`), `null`도 같은 값으로 취급 |
| integration | `load_batch` | 적재 배치 하나 | `id` |
| integration | `stg_record` | 받은 원본 레코드 하나 | (`load_batch_id`, `source_key`) |
| integration | `feed_cursor` | 원천과 피드별 마지막 커서 | (`source_system`, `feed`) |

Spring Batch의 메타 테이블 6개(`batch_job_instance`, `batch_job_execution`, `batch_job_execution_params`, `batch_job_execution_context`, `batch_step_execution`, `batch_step_execution_context`)와 시퀀스 3개는 `integration`의 적재 잡이 쓰는 잡 저장소다. 애플리케이션 코드는 이 테이블을 직접 읽거나 쓰지 않고, Spring Batch의 `JobRepository`만 쓴다.

```mermaid
erDiagram
    FX_RATE_SET ||--o{ FX_RATE : has
    FX_RATE_SET ||--o{ PLAN_VERSION : pins
    PLAN_VERSION ||--o{ PLAN_LINE : contains
    PLAN_VERSION ||--o{ DEPLOYMENT_ASSIGNMENT : contains
    PLAN_VERSION ||--o{ PERIOD_CLOSE : baselines
    TRADE ||--o{ PLAN_LINE : scopes
    ACCOUNT ||--o{ PLAN_LINE : measures
    TRADE ||--o{ ACTUAL_LINE : scopes
    ACCOUNT ||--o{ ACTUAL_LINE : measures
    VOYAGE |o--o{ ACTUAL_LINE : details
    VESSEL ||--o{ VOYAGE : sails
    TRADE ||--o{ VOYAGE : routes
    VOYAGE ||--o{ VOYAGE_ESTIMATE_LINE : estimates
    ACCOUNT ||--o{ VOYAGE_ESTIMATE_LINE : measures
    VESSEL ||--o{ DEPLOYMENT_ASSIGNMENT : assigned
    TRADE ||--o{ DEPLOYMENT_ASSIGNMENT : served
    PERIOD_CLOSE ||--o{ CLOSE_VARIANCE : freezes
    PERIOD_CLOSE ||--o{ CLOSE_KPI : freezes
    LOAD_BATCH ||--o{ STG_RECORD : stages
```

## 3. DB가 직접 지키는 규칙

애플리케이션 검증이 1차 방어선이고 아래는 2차 방어선이다. 둘 다 있어야 한다.

| 규칙 | 수단 |
| --- | --- |
| INV-P1 확정 버전과 수치의 불변 | 트리거 `trg_plan_version_guard`, `trg_plan_line_guard`. `trg_plan_version_guard`는 확정된 버전 행의 수정과 삭제를, `trg_plan_line_guard`는 확정된 버전의 수치에 대한 삽입·수정·삭제를 거부. 수치의 수정은 바꾸기 전과 뒤의 버전을 모두 봄(V5). 위반 시 SQLSTATE `23514` |
| INV-D2 확정 버전의 배선 계획 불변 | 트리거 `trg_deployment_assignment_guard`(V4). 확정된 버전의 배정에 대한 삽입·수정·삭제를 거부. 수정은 바꾸기 전과 뒤의 버전을 모두 봄. 위반 시 SQLSTATE `23514` |
| 확정 상태와 확정 정보의 일치 | `ck_plan_version_confirmed` |
| INV-P3 계획 수치의 유일성 | `uq_plan_line` |
| INV-A1 실적의 원천 유일성 | `uq_actual_line_source` |
| 비용 계정만 비용 분류를 가짐 | `ck_account_cost_class` |
| 금액 계정만 단위가 `MONEY` | `ck_account_unit` |
| 마감 상태와 마감 정보의 일치 | `ck_period_close_closed` |
| 전체 범위 지표의 유일성 | `uq_close_kpi` (`unique nulls not distinct`) |
| 거부된 레코드에는 사유가 있음 | `ck_stg_record_reject` |
| INV-L2 같은 (원천, 피드)에 끝나지 않은 적재 배치는 하나 | `uq_load_batch_active` (`status in ('RECEIVING', 'STAGED')`인 줄의 부분 유일 인덱스, V3) |

트리거가 올린 `23514`는 애플리케이션 버그 신호다. 정상 경로에서는 애플리케이션 검증이 먼저 `409`로 응답하므로 트리거까지 가지 않는다. 트리거 오류는 `500`으로 두고 로그에 남긴다.

## 4. 읽기 모델

다른 모듈의 테이블을 직접 읽지 않는다는 규칙의 유일한 예외다.

- `performance` 모듈의 **읽기 전용** 집계 SQL은 `plan_line`, `plan_version`, `fx_rate`, `account`, `trade`, `voyage`, `voyage_estimate_line`, `vessel`을 조인할 수 있다.
- 쓰기는 예외가 없다. `performance`가 `plan_line`에 쓰는 일은 없다.
- 집계 SQL은 `JdbcClient`와 이름 있는 파라미터로 작성하고 `internal/persistence`에 둔다. JPA 엔터티로 집계하지 않는다.

기준 SQL:

| 파일 | 용도 |
| --- | --- |
| `docs/sql/variance.sql` | 계획 대비 실적 차이. 지표도 이 결과에서 계산 |
| `docs/sql/actual-upsert.sql` | 실적 한 줄의 멱등 upsert |

기준 SQL과 다른 결과를 내는 구현은 버그다. 성능을 위해 고칠 수 있지만 `docs/06-testing.md`의 골든 값이 그대로 나와야 한다.

구현(M4):

- `performance.internal.persistence.VarianceRepository`는 기준 SQL에 두 가지만 더했다. 결과에 `trade_id`를 내고, 항로를 지정한 조회면 두 집계(`p`, `act`) 안에 `trade_id = :tradeId` 조건을 넣는다. 그 밖의 문장은 기준 SQL과 같다. `VarianceSqlTests`가 기준 파일을 그대로 실행한 결과와 비교한다.
- 환율이 없는 줄이 있으면(`missing_fx > 0`) 같은 범위에서 환율이 없는 (월, 통화)를 따로 조회해 `422 fx-rate-missing`의 `errors`를 만든다.
- 마감 스냅샷(M5, `CloseSnapshotRepository`)은 `performance`의 테이블이다. 읽을 때 `trade`, `account`만 조인하고, 차이와 차이율은 저장된 계획·실적 값에서 기준 SQL과 같은 식(`actual − plan`, `round((actual − plan) / abs(plan) * 100, 2)`)으로 다시 계산한다. `close_variance`에는 이 두 값의 컬럼이 없다. `close_kpi`의 값은 `numeric(19,4)`에 지표 자리수로 반올림된 값이 들어가므로, 읽을 때 지표 자리수로 되돌리는 것은 값을 바꾸지 않는다.
- 항차 채산의 합계(`VoyageResultRepository`)는 `voyage_estimate_line` 또는 `actual_line`(`voyage_id`로)을 `account`, `fx_rate`와 조인해 계정별로 더한다. 환산은 기준 SQL과 같이 줄마다 `round(value * rate_to_usd, 2)`다.

## 5. 매핑

| DB | Java | 방법 |
| --- | --- | --- |
| `period date` | `Period` | `AttributeConverter<Period, LocalDate>` |
| `value numeric(19,4)` + `currency` | `LineValue` | 엔터티는 `BigDecimal value`와 `String currency`를 갖고, 도메인으로 나올 때 계정 단위를 보고 `Quantity` 또는 `Amount`로 만든다 |
| 상태 `varchar` | `enum` | `@Enumerated(EnumType.STRING)` |
| `row_version bigint` | `long` | `@Version` |
| `jsonb` | `record` 또는 `Map` | `@JdbcTypeCode(SqlTypes.JSON)` |
| `timestamptz` | `Instant` | |

- `spring.jpa.hibernate.ddl-auto=validate`로 엔터티와 스키마의 불일치를 시작할 때 잡는다.
- `spring.jpa.open-in-view=false`.
- 엔터티에 `equals`와 `hashCode`를 식별자 기준으로 직접 구현한다. Lombok은 쓰지 않는다.

## 6. 마이그레이션

- Flyway가 `src/main/resources/db/migration`의 파일을 순서대로 적용한다.
- 파일 이름은 `V<번호>__<snake_case 설명>.sql`.
- M1을 마치기 전까지는 `V1__baseline.sql`을 직접 고칠 수 있다. 그 뒤로는 적용된 파일을 고치지 않고 새 번호의 파일을 추가한다.
- Spring Batch의 메타 테이블은 손으로 쓰지 않는다. M3에서 의존성으로 받은 `spring-batch-core` jar 안의 `schema-postgresql.sql`을 그대로 복사해 `V2__spring_batch_metadata.sql`로 추가하고, `spring.batch.jdbc.initialize-schema=never`로 둔다.
    - 2026-12-18(M3): 이 방식은 JDBC 잡 저장소가 전제인데, Spring Boot 4의 `spring-boot-starter-batch`에는 JDBC 저장소가 없다. 그래서 의존성을 `spring-boot-starter-batch-jdbc`(테스트는 `spring-boot-starter-batch-jdbc-test`)로 바꿨다. 근거는 `docs/adr/0002-java-27-spring-boot-4-2.md`의 변경 기록.
    - V2는 `spring-batch-core-6.1.0.jar`의 `org/springframework/batch/core/schema-postgresql.sql`과 바이트까지 같다. Spring Batch 버전을 올릴 때 스키마가 바뀌면 새 번호의 마이그레이션으로 옮긴다(V2를 고치지 않는다).
    - 잡 저장소의 생성 트랜잭션 격리 수준은 `spring.batch.jdbc.isolation-level-for-create=read-committed`다. 기본값 `SERIALIZABLE`은 PostgreSQL에서 원천 여러 개가 동시에 잡을 만들 때 직렬화 실패를 낼 수 있다. 적재 잡은 실행마다 식별 파라미터(`loadBatchId`)가 달라 같은 잡 인스턴스를 두 번 만들 일이 없으므로 `READ COMMITTED`로 충분하다.
- `V3__load_batch_single_active.sql`(M3)은 INV-L2의 2차 방어선인 부분 유일 인덱스 `uq_load_batch_active`를 더한다. 1차 방어선은 제출 시점의 점유(`docs/05-integration-batch.md` 4절)다.
- `V4__deployment_assignment_guard.sql`(M6 이후 추가)은 INV-D2의 2차 방어선인 트리거 `trg_deployment_assignment_guard`와 함수 `deployment_assignment_guard()`를 더한다. V1의 `plan_line_guard`와 같은 방식이다. 1차 방어선은 `deployment`의 상태 검사와 버전 행 잠금(`docs/02-domain-model.md` 7절)이다. 트리거는 확정된 버전의 줄만 거부하므로 `DRAFT` 버전의 배선 저장, 확정된 버전을 원본으로 한 복사(새 `DRAFT` 버전에 삽입), `DRAFT` 버전 삭제의 `on delete cascade`, 배정이 있는 버전의 확정(`plan_version`만 바뀜)은 그대로 된다.
- `V5__plan_line_guard_old_version.sql`(M6 이후 추가)은 트리거 함수 `plan_line_guard()`만 `create or replace`로 바꾼다. V1의 함수는 `UPDATE`에서 바꾼 뒤의 버전(`new.plan_version_id`)만 봐서, `update plan_line set plan_version_id = <DRAFT> where plan_version_id = <CONFIRMED>`처럼 확정된 버전의 수치를 다른 버전으로 옮기는 SQL을 막지 못했다(INV-P1의 2차 방어선에 난 빈틈). V5부터는 V4의 `deployment_assignment_guard`와 같은 모양으로, `UPDATE`와 `DELETE`는 바꾸기 전 버전을, `INSERT`와 `UPDATE`는 바꾼 뒤 버전을 본다. 트리거 `trg_plan_line_guard`의 정의, 오류 메시지, SQLSTATE `23514`는 그대로다. `DRAFT` 버전의 수치 입력과 삭제, 버전 복사(새 `DRAFT` 버전에 삽입), 수치나 배정이 있는 `DRAFT` 버전의 삭제(`on delete cascade`. 부모 행이 먼저 지워져 상태 조회가 `null`이므로 거부하지 않는다), 확정은 그대로 된다.
    - `plan_version_guard()`에는 같은 빈틈이 없다. 트리거가 `update or delete`에만 걸리고 `old.status`를 보므로 확정된 행은 어떤 수정(상태, 식별자 포함)과 삭제로도 바뀌지 않는다. 확정(`DRAFT` → `CONFIRMED`)은 `old.status`가 `DRAFT`라 통과한다. 처음부터 `CONFIRMED`로 넣는 삽입은 기존의 확정된 버전을 바꾸지 않고, 그 버전에는 `trg_plan_line_guard`가 수치를 넣지 못하게 하므로 INV-P1의 빈틈이 아니다.
    - 행 트리거는 `TRUNCATE`에 반응하지 않는다. `TRUNCATE`는 테이블 소유자 권한이 필요한 운영 작업이고 테스트의 데이터 정리(`DatabaseCleaner`)가 쓰므로 막지 않는다.
- 스키마를 바꾸면 이 문서의 표와 ERD를 같은 변경에서 고친다.

## 7. 인덱스

기본 키와 유일 조건이 만드는 인덱스 외에 아래가 있다.

| 인덱스 | 쓰는 조회 |
| --- | --- |
| `ix_actual_line_period` (`period`, `trade_id`, `account_id`) | 차이 조회 |
| `ix_actual_line_voyage` (`voyage_id`, 부분 인덱스) | 항차 채산 |
| `ix_voyage_trade_departure` (`trade_id`, `departure_date`) | 항차 목록 |
| `ix_load_batch_source` (`source_system`, `feed`, `started_at desc`) | 적재 이력, 마감 선행 조건 |
| `ix_stg_record_status` (`load_batch_id`, `status`) | 청크 처리 |
| `ix_job_status_created` (`status`, `created_at`) | 작업 조회, 재시작 정리 |
| `ix_audit_log_entity` (`entity_type`, `entity_id`) | 감사 조회 |

`plan_line`의 조회는 유일 조건 인덱스(`plan_version_id`로 시작)가 처리한다. 인덱스를 더할 때는 실행 계획으로 필요를 확인한 뒤 더한다.
