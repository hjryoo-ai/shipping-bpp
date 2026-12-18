# shipping-bpp 시작 묶음

해운 사업계획·성과관리 백엔드를 Claude Code로 구현하기 위한 지시 파일과 설계 문서다. 코드는 아직 없다. Claude Code가 이 문서를 읽고 마일스톤 순서대로 만든다.

채용 공고를 근거로 **예측한 가상의 시스템**이다. 실제 회사의 시스템과 무관하다.

## 준비물

| 항목 | 버전 | 용도 |
| --- | --- | --- |
| JDK | 27 | 컴파일과 실행. Gradle 툴체인이 설치된 JDK 27을 찾는다 |
| Gradle | 9.8.0 이상 | 래퍼를 만들 때 한 번만 필요 |
| Docker | | 로컬 DB와 통합 테스트(Testcontainers) |
| Claude Code | | 구현 |

## 시작하는 방법

1. 압축을 풀고 폴더에서 `git init`을 실행한다.
2. Gradle 래퍼를 만든다: `gradle wrapper --gradle-version latest`
3. 폴더에서 `claude`를 실행하고 폴더를 신뢰한다. `.claude/settings.json`의 허용 규칙은 폴더를 신뢰한 뒤에 적용된다.
4. `/context all`을 실행해 **Memory files** 목록에 `CLAUDE.md`가 있는지 확인한다.
5. `/milestone M0`을 실행한다. 끝나면 보고를 읽고 `/milestone M1`로 넘어간다.

## 파일 구성

| 경로 | 내용 | Claude Code가 읽는 때 |
| --- | --- | --- |
| `CLAUDE.md` | 프로젝트 지시. 전제, 기준선, 명령, 작업 방식, 핵심 규칙 | 매 세션 시작 |
| `.claude/rules/*.md` | 경로별 세부 규칙 5개(Java, 영속성, 웹 API, 연계, 테스트) | 해당 경로의 파일을 다룰 때 |
| `.claude/skills/milestone/SKILL.md` | `/milestone M2` 명령의 절차 | 명령을 실행할 때 |
| `.claude/settings.json` | 권한. 빌드 명령 허용, 커밋과 푸시는 확인, `.env` 읽기 금지 | 항상 |
| `docs/00-context.md` | 배경, 사실과 가정, 용어 | 필요할 때 |
| `docs/01-architecture.md` | 모듈, 허용 의존, 패키지, 보안, 오류 응답, 설정 | 필요할 때 |
| `docs/02-domain-model.md` | 엔터티, 불변 규칙(`INV-…`), 계산식 | 필요할 때 |
| `docs/03-database.md` | 테이블, DB가 지키는 규칙, 읽기 모델, 마이그레이션 | 필요할 때 |
| `docs/04-api.md`, `docs/openapi.yaml` | API 규칙과 계약(엔드포인트 35개) | 필요할 때 |
| `docs/05-integration-batch.md` | 수신 계약, 적재 절차, 월 마감, 최적화 연계 | 필요할 때 |
| `docs/06-testing.md` | 테스트 전략과 골든 값 | 필요할 때 |
| `docs/07-milestones.md` | M0~M6의 작업과 완료 조건 | 마일스톤마다 |
| `docs/adr/` | 결정 기록 4건 | 필요할 때 |
| `docs/sql/` | 기준 SQL 2개(차이 조회, 실적 upsert) | 필요할 때 |
| `docs/diagrams.html` | 문서의 그림 6개를 모은 사람용 미리보기. 브라우저로 연다. Mermaid를 CDN에서 불러온다 | 읽지 않음 |
| `src/main/resources/db/migration/V1__baseline.sql` | 스키마(테이블 21개, 트리거 2개) | M0부터 |
| `src/test/resources/fixtures/` | 골든 데이터(SQL)와 파일 모드 적재용 JSON Lines | 테스트 |
| `build.gradle.kts`, `settings.gradle.kts`, `compose.yaml`, `application*.yaml` | 빌드와 실행 설정 초안 | M0 |

설계 문서는 `CLAUDE.md`에 import하지 않았다. import하면 매 세션의 컨텍스트에 전부 실리기 때문이다. `CLAUDE.md`가 작업별로 읽을 문서를 가리킨다.

## 확인한 것과 확인하지 못한 것

| 대상 | 상태 |
| --- | --- |
| `V1__baseline.sql`, 골든 데이터, 기준 SQL 2개 | PostgreSQL 19.0 엔진(PGlite, 인프로세스 빌드)에서 실행해 확인. 제약과 트리거의 거부 동작 포함 |
| `docs/06-testing.md`의 차이, 지표, 반올림, 항차 채산 기대값 | 같은 엔진에서 계산한 값 |
| 배선 기준 휴리스틱 예시 | 별도 스크립트로 계산한 값 |
| `docs/openapi.yaml` | OpenAPI 3.1 검증 통과 |
| 문서 안의 Java 예시 | JDK 21에서 프리뷰 옵션으로 컴파일 확인. JDK 27에서는 확인하지 못함 |
| Mermaid 그림 6개 | 문법 검사 통과. Mermaid 12.4.1과 헤드리스 Chrome으로 그려서 확인 |
| `build.gradle.kts`, `application*.yaml`, `compose.yaml` | M0에서 확인. Gradle 9.9.4, JDK 27 툴체인으로 `./gradlew build` 통과. `local` 프로필로 `compose.yaml`의 DB에 붙어 Flyway 적용 |
| `postgres:19` Docker 이미지, JDBC 드라이버, Flyway의 PostgreSQL 19 지원 | M0에서 확인. 이미지, 드라이버 42.7.14, Flyway 12.11.0 모두 동작. Flyway는 "검증한 최신 버전은 18"이라는 경고만 낸다 |

## 처음 설계안에서 달라진 점

| 항목 | 처음 설계안 | 이 묶음 |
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
