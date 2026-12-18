# ADR-0002. 기술 기준선: Java 27, Spring Boot 4.2, PostgreSQL 19

- 상태: 채택
- 날짜: 2026-12-16

## 배경

요구는 "Java 최신 안정 버전 기준"이다. 2026-12-16에 확인한 사실은 다음과 같다.

| 항목 | 확인한 사실 |
| --- | --- |
| Java 27 | 2026-09-15 정식 출시. JDK 25 이후 두 번째 비LTS 릴리스 |
| Java 25 | 가장 최근의 LTS |
| Java 27의 프리뷰·인큐베이터 | Structured Concurrency(7차 프리뷰), Lazy Constants(3차 프리뷰), 원시 타입 패턴(5차 프리뷰), PEM 인코딩(3차 프리뷰), Vector API(12차 인큐베이터) |
| Spring Boot 4.2.0 | Java 17 이상 필요, Java 27까지 호환. Spring Framework 7.1.0 이상 필요. Gradle 8.14 이상과 9.x 지원 |
| Spring Modulith 2.2 | Spring Boot 4.2에 맞춰 빌드된 라인. 안정 버전 2.2.0 |
| Gradle 9.8.0 | Java 27을 데몬과 툴체인 모두에서 지원하는 첫 버전 |
| PostgreSQL 19 | 2026-11-19 출시 |
| Testcontainers 2 | 모듈 이름에 `testcontainers-` 접두사. 예: `testcontainers-postgresql` |

## 결정

- JDK는 Java 27. Gradle 툴체인으로 고정한다.
- 프리뷰와 인큐베이터 기능은 쓰지 않는다. `--enable-preview`를 빌드에 넣지 않는다.
- 쓰는 언어 기능은 모두 Java 25에서도 정식인 것으로 한정한다: `record`, `sealed`, `switch` 패턴 매칭, 레코드 패턴, 이름 없는 변수, 가상 스레드, Stream Gatherers, Scoped Values.
- Spring Boot 4.2.0, Spring Modulith 2.2.0. 그 밖의 라이브러리 버전은 Spring Boot의 의존성 관리에 맡긴다.
- DB는 PostgreSQL 19. 스키마는 PostgreSQL 15 이상이면 동작하는 구문만 쓴다.

## 결과

- 비LTS 릴리스는 다음 버전이 나오면 업데이트가 끝난다. JDK 교체를 반기마다 릴리스 일정에 넣어야 한다.
- 장기 지원이 필요하면 `build.gradle.kts`의 툴체인 숫자를 25로 바꾼다. 코드는 바꾸지 않아도 된다. 달라지는 것은 JVM 기본값뿐이다(Java 27은 G1이 모든 환경의 기본 GC이고 컴팩트 객체 헤더가 기본 적용).
- PostgreSQL 19는 나온 지 한 달이 안 됐다. M0에서 드라이버와 Flyway가 동작하지 않으면 18로 내리고 아래에 기록한다.

## 변경 기록

(M0에서 기준선을 바꾸면 날짜, 바꾼 항목, 이유를 여기에 적는다.)

### 2026-12-18 Spring Batch 스타터를 JDBC 스타터로 교체 (M3)

| 항목 | 이전 | 이후 |
| --- | --- | --- |
| 운영 의존성 | `spring-boot-starter-batch` | `spring-boot-starter-batch-jdbc` |
| 테스트 의존성 | `spring-boot-starter-batch-test` | `spring-boot-starter-batch-jdbc-test` |

- 이유: Spring Boot 4의 `spring-boot-starter-batch`에는 JDBC 잡 저장소가 없다. `docs/03-database.md` 6절의 방식(메타 테이블을 Flyway로 만들고 `spring.batch.jdbc.initialize-schema=never`)은 JDBC 저장소(`JdbcDefaultBatchConfiguration`)가 전제다. JDBC 저장소의 자동 구성(`BatchJdbcAutoConfiguration`)과 `spring.batch.jdbc.*` 속성은 `spring-boot-batch-jdbc` 모듈에 있고, 이 모듈은 `spring-boot-starter-batch-jdbc`가 가져온다.
- 확인한 근거: Spring Boot 4.2.0 참조 문서의 스타터 표(`reference/using/build-systems.html`)에 `spring-boot-starter-batch-jdbc`("Starter for using Spring Batch with JDBC")와 `spring-boot-starter-batch-jdbc-test`가 있다. Maven Central에 두 아티팩트의 4.2.0이 있다. `spring-boot-starter-batch-jdbc-4.2.0.pom`은 `spring-boot-starter-batch`, `spring-boot-starter-jdbc`, `spring-boot-batch-jdbc`에 의존한다. Spring Batch 버전은 Spring Boot가 관리한다(6.1.0).
- 그 밖의 라이브러리는 더하지 않았다.
