---
paths:
  - "src/main/java/**/internal/persistence/**"
  - "src/main/java/**/internal/domain/**"
  - "src/main/resources/db/migration/**"
  - "docs/sql/**"
---

# 영속성과 마이그레이션 규칙

스키마의 기준은 `src/main/resources/db/migration/V1__baseline.sql`, 설명은 `docs/03-database.md`다.

## 테이블 소유

- 모듈은 자기 테이블에만 쓴다. 소유 관계는 `docs/03-database.md` 2절의 표.
- 다른 모듈의 데이터가 필요하면 그 모듈의 공개 API를 호출한다.
- 예외는 `performance`의 읽기 전용 집계 SQL뿐이다. 조인할 수 있는 테이블은 `docs/03-database.md` 4절에 적힌 것만이다.

## JPA

- 엔터티는 `internal/domain`에 두고 모듈 밖으로 내보내지 않는다.
- 상태와 분류는 `@Enumerated(EnumType.STRING)`.
- `row_version` 컬럼이 있으면 `@Version`.
- 월은 `Period`로 두고 `AttributeConverter`로 `LocalDate`(그 달 1일)와 바꾼다.
- 연관 관계는 기본을 지연 로딩으로 두고, 다른 모듈의 엔터티를 연관으로 참조하지 않는다. 식별자만 가진다.
- `spring.jpa.hibernate.ddl-auto`는 `validate`. 엔터티로 스키마를 만들지 않는다.

## SQL

- 집계와 upsert는 `JdbcClient`와 이름 있는 파라미터로 쓴다.
- 값을 문자열 연결로 SQL에 넣지 않는다.
- 차이 조회와 실적 upsert는 `docs/sql/`의 기준 SQL과 같은 결과를 내야 한다.
- 환산은 SQL에서 `round(value * rate_to_usd, 2)`로 줄마다 한 뒤 `sum`한다.
- 여러 줄을 넣을 때는 배치 삽입을 쓴다. 줄마다 왕복하지 않는다.

## 마이그레이션

- 파일 이름은 `V<번호>__<snake_case 설명>.sql`.
- M1이 끝난 뒤에는 적용된 파일을 고치지 않는다. 새 번호의 파일을 추가한다.
- 스키마를 바꾸면 `docs/03-database.md`의 표와 ERD를 같은 변경에서 고친다.
- 확정 버전을 지키는 트리거(`trg_plan_version_guard`, `trg_plan_line_guard`)를 끄거나 우회하지 않는다.
- Spring Batch 메타 테이블은 `spring-batch-core` jar의 `schema-postgresql.sql`을 그대로 복사해 추가한다. 손으로 쓰지 않는다.
