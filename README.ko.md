# shipping-bpp

[English](README.md) | 한국어

자동차 운반선 해운 사업의 사업계획·성과관리(Business Planning & Performance) 백엔드다. 항로와 월 단위의 계획을 버전으로 관리하고, 원천 시스템에서 받은 실적과 대조해 차이와 지표를 계산하고, 월 마감 때 결과를 고정한다. 화면은 없고 REST API와 배치만 있다.

채용 공고 한 건을 근거로 **예측한 가상의 시스템**이다. 실제 회사의 시스템, 데이터, API와 무관하다.

## 하는 일

- 계획 버전: 예산과 전망은 월, 항로, 계정 단위의 수치를 가진다. 확정된 버전은 바뀌지 않는다. 고치려면 복사해서 새 버전을 만든다.
- 실적 적재: 원천 데이터를 파일이나 HTTP로 받아 스테이징에 쌓고, 원천이 알려준 건수와 합계에 대사한 뒤 멱등하게 반영한다. 대사가 맞지 않은 배치는 한 건도 반영하지 않는다.
- 차이와 지표: 계정별 계획 대비 실적 차이와, 계정 합계에서 계산한 지표 6종을 낸다. 금액은 줄 단위로 USD로 환산한다.
- 월 마감: 마감하면 그 달의 차이와 지표를 스냅샷으로 저장한다. 마감된 월에 늦게 온 실적은 거부하고 사유를 남긴다.
- 항차: 항차 예상 채산을 입력하고 항차 채산 결과를 조회한다. 일당 TCE를 포함한다.
- 배선: 선박을 항로에 배정한다. 기준 휴리스틱이 있고, 외부 최적화 엔진에 계산을 맡기는 HTTP 어댑터가 있다.

## 기술 기준선

| 항목 | 버전 |
| --- | --- |
| Java | 27 (Gradle 툴체인). 프리뷰 기능을 쓰지 않는다 |
| Spring Boot | 4.2.0 (Spring Framework 7.1, Spring Security 7.2, Jackson 3) |
| Spring Modulith | 2.2.0 |
| Spring Batch | 6.1 (적재 잡) |
| 빌드 | Gradle 9.9.4 래퍼, Kotlin DSL |
| DB | PostgreSQL 19, Flyway 마이그레이션 `V1`~`V5` |
| 테스트 | JUnit, Testcontainers 2(PostgreSQL) |

## 아키텍처

모듈러 모놀리스다. `com.example.bpp` 바로 아래 패키지 하나가 Spring Modulith 모듈 하나다.

| 모듈 | 책임 |
| --- | --- |
| `shared` | 값 타입(`Money`, `Period`), 공통 예외. Spring 의존 없음 |
| `platform` | 보안, 오류 응답, 작업(job) 추적, 감사 로그, 시계 |
| `masterdata` | 선박, 항로, 항구, 계정, 환율표, 연료 단가 |
| `planning` | 계획 버전과 수치, 버전 복사와 확정 |
| `voyage` | 항차, 항차 예상 채산 |
| `deployment` | 배선 계획, 최적화 포트와 기준 휴리스틱 |
| `performance` | 실적, 계획 대비 차이, 지표, 항차 채산 결과, 월 마감 |
| `integration` | 원천 시스템 어댑터, 스테이징, 대사, 적재 잡, 최적화 HTTP 어댑터 |

- 다른 모듈은 모듈 최상위 패키지의 타입만 쓸 수 있고, 거기에는 인터페이스와 `record`만 둔다. 나머지는 `internal` 아래에 있다.
- 허용 의존은 `docs/01-architecture.md` 3절의 표와 같고 `ModularityTests`가 검증한다.
- `integration`은 업무 모듈을 호출한다. 업무 모듈은 `integration`을 모른다.
- 모듈 간 통신은 공개 API의 직접 호출이다. 애플리케이션 이벤트를 쓰지 않는다.

## 시작하기

준비물:

- JDK 27: 컴파일과 실행에 쓴다. Gradle 툴체인이 설치된 JDK 27을 찾는다. 자동으로 내려받지는 않는다.
- Docker: 로컬 DB와 통합 테스트(Testcontainers)에 쓴다.

빌드와 테스트:

```bash
./gradlew build                                       # 컴파일, 전체 테스트, 모듈 경계 검증
./gradlew test --tests "com.example.bpp.planning.*"   # 모듈 하나의 테스트
./gradlew test --tests "*ModularityTests"             # 모듈 경계 검증만
```

로컬 실행. `local` 프로필은 환경 변수 `BPP_LOCAL_JWT_SECRET`의 키로 서명한 HS256 토큰을 검증한다. 두 터미널에 같은 값을 넣어야 한다.

```bash
# 터미널 1
docker compose up -d db
export BPP_LOCAL_JWT_SECRET='<32바이트 이상의 임의 문자열>'
./gradlew bootRun --args='--spring.profiles.active=local'
```

```bash
# 터미널 2
export BPP_LOCAL_JWT_SECRET='<같은 문자열>'
TOKEN=$(./gradlew -q localJwt --args='alice bpp.read')
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/accounts
```

토큰은 8시간 동안 유효하다. `localJwt`는 사용자 식별자 하나와 scope 여러 개를 받는다. 인증 없이 열리는 경로는 `GET /actuator/health`뿐이다.

## API

계약은 `docs/openapi.yaml`이다(operation 37개). 기준 경로는 `/api/v1`이다.

| 영역 | 엔드포인트 |
| --- | --- |
| 기준정보 | `GET` `POST /vessels`, `PUT /vessels/{id}/active`, `GET` `POST /trades`, `PUT /trades/{id}/active`, `GET` `POST /ports`, `GET /accounts`, `GET` `POST /fx-rate-sets`, `GET` `PUT /fx-rate-sets/{id}/rates`, `GET` `PUT /fuel-prices` |
| 계획 | `GET` `POST /plan-versions`, `GET` `DELETE /plan-versions/{id}`, `GET` `PUT /plan-versions/{id}/lines`, `POST /plan-versions/{id}/confirm` |
| 배선 | `GET` `PUT /plan-versions/{id}/deployment`, `POST /plan-versions/{id}/deployment/optimize` |
| 항차 | `GET /voyages`, `GET /voyages/{id}`, `PUT /voyages/{id}/estimate`, `GET /voyages/{id}/result` |
| 성과 | `GET /performance/variance`, `GET /performance/kpis` |
| 월 마감 | `GET` `POST /closings/{period}` |
| 연계 | `GET` `POST /integration/loads`, `GET /integration/loads/{id}` |
| 작업 | `GET /jobs/{jobId}` |

OAuth2 리소스 서버다. JWT의 `scope` 클레임으로 권한을 판단하고, 권한 확인은 요청 본문 검증보다 먼저 한다.

| scope | 허용하는 동작 |
| --- | --- |
| `bpp.read` | 모든 `GET` |
| `bpp.masterdata.write` | 기준정보 생성과 변경 |
| `bpp.plan.write` | 계획 버전과 수치, 항차 예상 채산, 배선 계획과 최적화 실행 |
| `bpp.plan.confirm` | 계획 버전 확정 |
| `bpp.close` | 월 마감 실행 |
| `bpp.integration` | 적재 실행 |

- 오류 응답은 RFC 9457 Problem Details(`application/problem+json`)이고 `code`가 붙는다. 검증 오류는 모든 위반을 위치와 함께 담는다.
- 소수는 JSON 문자열로 주고받는다. 월은 `yyyy-MM`, 시각은 ISO-8601 UTC다.
- 적재, 월 마감, 최적화는 `202`와 `GET /jobs/{jobId}`를 가리키는 `Location` 헤더로 답한다.

## 설정

| 속성 | 뜻 | 기본값 |
| --- | --- | --- |
| `bpp.plan.max-lines-per-request` | 수치 일괄 입력 한 번의 최대 줄 수 | `5000` |
| `bpp.integration.chunk-size` | 적재 청크 크기 | `500` |
| `bpp.integration.sources.<source>.mode` | `file`, `http`, `disabled` | `disabled` |
| `bpp.integration.sources.<source>.inbox-dir` | 파일 모드의 수신 폴더 | 없음 |
| `bpp.integration.sources.<source>.base-url` | HTTP 모드의 기준 주소 | 없음 |
| `bpp.integration.sources.<source>.cron` | 정기 적재의 cron 식 | 없음(정기 실행 안 함) |
| `bpp.deployment.optimizer.mode` | `greedy`, `http` | `greedy` |
| `bpp.deployment.optimizer.base-url` | HTTP 모드의 기준 주소 | 없음 |

`<source>`는 `ops`, `cargo`, `finance`, `crm`, `market` 중 하나다.

| 프로필 | 용도 | DB | 인증 |
| --- | --- | --- | --- |
| `local` | 개발자 PC | `compose.yaml`의 PostgreSQL | `BPP_LOCAL_JWT_SECRET`으로 서명한 HS256 토큰 |
| `test` | 자동 테스트 | Testcontainers | 테스트가 만든 키 |
| (기본) | 운영 | `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUERURI`의 발급자 |

비밀값은 환경 변수로만 받는다. `compose.yaml`의 로컬 DB 기본 비밀번호만 예외다. 기본 프로필은 발급자 주소가 없으면 시작하지 않는다.

## 지켜야 하는 규칙

불변 규칙의 전체 목록(`INV-…`, 35개)은 `docs/02-domain-model.md`와 `docs/05-integration-batch.md`에 있다. 규칙마다 규칙 번호로 시작하는 이름의 테스트가 있다. 그중 핵심은 다음과 같다.

- 확정된 계획 버전과 그 수치는 수정하거나 삭제하지 않는다. 애플리케이션이 검사하고 DB 트리거가 한 번 더 막는다.
- 마감 중이거나 마감된 월의 실적과 스냅샷은 바꾸지 않는다.
- 금액, 수량, 환율에 `float`와 `double`을 쓰지 않는다. `BigDecimal`과 `Money`만 쓴다. 반올림은 `HALF_UP`이다.
- USD 환산은 줄 하나씩 소수 2자리로 만든 뒤 합산한다. 합산한 뒤 환산하지 않는다.
- 실적 적재는 멱등이다. 원천 키가 같으면 원천의 수정 시각이 더 최신일 때만 덮어쓴다.
- 0으로 나누는 지표는 예외가 아니라 `null`이다. 지표는 계정 합계에서 계산하고 비율의 평균을 내지 않는다.

## 테스트

`./gradlew build`는 테스트 810개를 실행한다. 그중 성능 확인 1개는 `BPP_PERF=true`를 줄 때만 돈다.

- 골든 값: 2027년 1월 데이터로 차이 17줄과 지표 18개가 `docs/06-testing.md`의 값과 문자열까지 같다. 월 마감 전과 후가 같다.
- 계약: 테스트가 응답을 `docs/openapi.yaml`과 대조한다.
- DB: 통합 테스트는 인메모리 DB가 아니라 Testcontainers의 PostgreSQL 19에서 돈다.
- 동시성: 경합하는 요청(확정과 수치 입력, 복사와 삭제, 같은 피드의 적재 두 건)을 정해진 순서로 붙잡았다 풀고, 잠금 대기는 `pg_stat_activity`로 확인한다.
- HTTP 모드와 기본 프로필: 두 번째 애플리케이션 컨텍스트가 원천과 최적화의 HTTP 어댑터를 로컬 가짜 서버에 연결하고, 가짜 발급자로 JWT를 검증한다.

## 문서

| 경로 | 내용 |
| --- | --- |
| `docs/00-context.md` | 배경, 사실과 가정, 용어 |
| `docs/01-architecture.md` | 모듈, 허용 의존, 보안, 오류 응답, 설정 |
| `docs/02-domain-model.md` | 엔터티, 불변 규칙(`INV-…`), 계산식 |
| `docs/03-database.md` | 테이블, DB가 지키는 규칙, 읽기 모델, 마이그레이션 |
| `docs/04-api.md`, `docs/openapi.yaml` | API 규칙과 계약 |
| `docs/05-integration-batch.md` | 수신 계약, 적재 절차, 월 마감, 최적화 연계 |
| `docs/06-testing.md` | 테스트 전략과 골든 값 |
| `docs/07-milestones.md` | M0~M6의 작업과 완료 조건 |
| `docs/adr/` | 결정 기록 4건 |
| `docs/sql/` | 기준 SQL 2개(차이 조회, 실적 upsert) |
| `docs/diagrams.html` | 문서의 그림 6개를 모은 미리보기. 브라우저로 연다 |

## 만든 방법

이 저장소는 시작 묶음에서 출발했다. 위의 설계 문서와 Claude Code용 지시 파일(`CLAUDE.md`, `.claude/rules/`, `/milestone` 스킬)이 그 묶음이고, 첫 커밋이 그 상태다. 그 뒤 Claude Code가 문서를 읽고 M0부터 M6까지 마일스톤 순서대로 코드를 구현했다. 단계마다 `./gradlew build`가 통과한 뒤에 끝냈고, 설계와 다르게 만들어야 할 때는 문서를 먼저 고쳤다.

## 범위와 알려진 한계

하지 않는 것: 화면, 예약·선적 서류·회계 전표의 생성, 실제 최적화 솔버, 마감된 월의 재오픈, 다중 회사 지원.

알려진 한계:

- 원천 피드와 최적화 엔진의 HTTP 형식은 이 프로젝트가 자체 정의한 계약이다(`docs/05-integration-batch.md`). 실제 시스템과 맞춰 본 적이 없다.
- 실적 레코드의 항로가 연결된 항차의 항로와 같은지는 검사하지 않는다.
- 행 트리거는 `TRUNCATE`에 반응하지 않는다. `TRUNCATE` 권한이 있는 DB 계정은 확정 버전의 방어선을 우회할 수 있다.
- Flyway가 "PostgreSQL 19는 검증한 최신 버전(18)보다 새 버전"이라고 경고한다. 마이그레이션은 동작한다.

## 처음 설계안에서 달라진 점

| 항목 | 처음 설계안 | 이 프로젝트 |
| --- | --- | --- |
| 월 마감 | Spring Batch 스텝 4개 | 한 트랜잭션. 줄 수가 적고 원자성이 더 중요하다 |
| 모듈 | 6개 | 8개. 값 타입(`shared`)과 공통 기반(`platform`)을 분리 |
| 비용 유형 | `sealed` 타입 4개 | 계정 데이터(비용 분류 `VOYAGE`, `VESSEL`). `sealed`는 값 종류와 적재 결과에 사용 |
| 일당 지표 | 일당 손익 하나 | 일당 손익(`RESULT_PER_DAY`)과 TCE(`TCE_PER_DAY`)를 구분 |
| CRM 연계 | 수신 대상 | 1차 범위에서 제외. 고객 단위의 수치가 모델에 없다 |
| DB | PostgreSQL(버전 미정) | PostgreSQL 19 |

## 근거로 삼은 문서

- Claude Code: [CLAUDE.md와 규칙](https://code.claude.com/docs/en/memory), [권한](https://code.claude.com/docs/en/permissions), [설정 파일](https://code.claude.com/docs/en/settings), [스킬](https://code.claude.com/docs/en/skills)
- Spring Boot 4.2.0: [시스템 요구 사항](https://docs.spring.io/spring-boot/4.2/system-requirements.html), [스타터 목록](https://docs.spring.io/spring-boot/4.2/reference/using/build-systems.html), [Gradle 의존성 관리](https://docs.spring.io/spring-boot/gradle-plugin/managing-dependencies.html)
- [Gradle 9.8.0 릴리스 노트](https://docs.gradle.org/9.8.0/release-notes.html)
- [Spring Modulith 2.2 RC1 공지](https://spring.io/blog/2026/10/23/spring-modulith-2-2-rc1-2-1-2-2-0-9-and-1-4-14-released/)
- [PostgreSQL 19 출시 공지](https://postgresql.org/about/news/postgresql-19-released-3449)
- [Testcontainers PostgreSQL 모듈](https://central.sonatype.com/artifact/org.testcontainers/testcontainers-postgresql)

## 라이선스

[MIT](LICENSE)
