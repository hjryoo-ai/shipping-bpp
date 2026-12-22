# shipping-bpp

English | [한국어](README.ko.md)

Backend for business planning and performance management (BPP) of a car carrier shipping business. It keeps plans by trade and month as versions, compares them with actuals received from source systems, calculates variances and KPIs, and freezes the results at month-end close. There is no UI: a REST API and batch jobs only.

This is a **hypothetical system** inferred from a single job posting. It is unrelated to any real company's systems, data or APIs.

## What it does

- Plan versions: budgets and forecasts hold figures per month, trade and account. A confirmed version never changes; the way to change it is to copy it into a new version.
- Actual loads: source data arrives as files or over HTTP, is staged, reconciled against the control totals of the source, and applied idempotently. A batch that does not reconcile applies nothing.
- Variance and KPIs: plan against actual per account, and six KPIs calculated from account totals. Amounts are converted to USD line by line.
- Month-end close: closing a month stores a snapshot of its variance and KPIs. A closed month rejects late actuals and records the reason.
- Voyages: voyage estimates and voyage results, including TCE per day.
- Deployment: assignment of vessels to trades, with a baseline heuristic and an HTTP adapter for an external optimizer.

## Stack

| Item | Version |
| --- | --- |
| Java | 27 (Gradle toolchain), no preview features |
| Spring Boot | 4.2.0 (Spring Framework 7.1, Spring Security 7.2, Jackson 3) |
| Spring Modulith | 2.2.0 |
| Spring Batch | 6.1 (load job) |
| Build | Gradle 9.9.4 wrapper, Kotlin DSL |
| Database | PostgreSQL 19, Flyway migrations `V1` to `V5` |
| Tests | JUnit, Testcontainers 2 with PostgreSQL |

## Architecture

A modular monolith. Each package directly under `com.example.bpp` is one Spring Modulith module.

| Module | Responsibility |
| --- | --- |
| `shared` | Value types (`Money`, `Period`), common exceptions. No Spring dependency |
| `platform` | Security, error responses, job tracking, audit log, clock |
| `masterdata` | Vessels, trades, ports, accounts, FX rate sets, fuel prices |
| `planning` | Plan versions and figures, copy and confirm |
| `voyage` | Voyages and voyage estimates |
| `deployment` | Deployment plans, optimizer port and baseline heuristic |
| `performance` | Actuals, variance, KPIs, voyage results, month-end close |
| `integration` | Source system adapters, staging, reconciliation, load job, HTTP optimizer adapter |

- Other modules may use only the types in a module's top-level package, and those are interfaces and records. Everything else lives under `internal`.
- Allowed dependencies are listed in `docs/01-architecture.md` section 3 and checked by `ModularityTests`.
- `integration` calls the business modules. The business modules do not know `integration`.
- Modules talk through direct calls to public APIs. Application events are not used.

## Getting started

You need:

- JDK 27 for compiling and running. Gradle looks for an installed JDK 27 through its toolchain support and does not download one.
- Docker for the local database and the integration tests (Testcontainers).

Build and test:

```bash
./gradlew build                                       # compile, all tests, module boundary check
./gradlew test --tests "com.example.bpp.planning.*"   # tests of one module
./gradlew test --tests "*ModularityTests"             # module boundaries only
```

Run locally. The `local` profile validates HS256 tokens signed with the key in `BPP_LOCAL_JWT_SECRET`, so both terminals need the same value.

```bash
# Terminal 1
docker compose up -d db
export BPP_LOCAL_JWT_SECRET='<any string of 32 bytes or more>'
./gradlew bootRun --args='--spring.profiles.active=local'
```

```bash
# Terminal 2
export BPP_LOCAL_JWT_SECRET='<the same string>'
TOKEN=$(./gradlew -q localJwt --args='alice bpp.read')
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/accounts
```

The token is valid for 8 hours. `localJwt` takes a subject followed by any number of scopes. `GET /actuator/health` is the only path open without a token.

## API

The contract is `docs/openapi.yaml` (37 operations). The base path is `/api/v1`.

| Area | Endpoints |
| --- | --- |
| Master data | `GET` `POST /vessels`, `PUT /vessels/{id}/active`, `GET` `POST /trades`, `PUT /trades/{id}/active`, `GET` `POST /ports`, `GET /accounts`, `GET` `POST /fx-rate-sets`, `GET` `PUT /fx-rate-sets/{id}/rates`, `GET` `PUT /fuel-prices` |
| Planning | `GET` `POST /plan-versions`, `GET` `DELETE /plan-versions/{id}`, `GET` `PUT /plan-versions/{id}/lines`, `POST /plan-versions/{id}/confirm` |
| Deployment | `GET` `PUT /plan-versions/{id}/deployment`, `POST /plan-versions/{id}/deployment/optimize` |
| Voyages | `GET /voyages`, `GET /voyages/{id}`, `PUT /voyages/{id}/estimate`, `GET /voyages/{id}/result` |
| Performance | `GET /performance/variance`, `GET /performance/kpis` |
| Month-end close | `GET` `POST /closings/{period}` |
| Integration | `GET` `POST /integration/loads`, `GET /integration/loads/{id}` |
| Jobs | `GET /jobs/{jobId}` |

The application is an OAuth2 resource server. The `scope` claim of the JWT decides what a caller may do, and the check runs before the request body is validated.

| Scope | Allows |
| --- | --- |
| `bpp.read` | Every `GET` |
| `bpp.masterdata.write` | Creating and changing master data |
| `bpp.plan.write` | Plan versions and figures, voyage estimates, deployment plans and optimization |
| `bpp.plan.confirm` | Confirming a plan version |
| `bpp.close` | Month-end close |
| `bpp.integration` | Starting a load |

- Errors are RFC 9457 problem details (`application/problem+json`) with a `code`. Validation errors list every violation with its position.
- Decimals travel as JSON strings. Months are `yyyy-MM`, timestamps ISO-8601 UTC.
- Loads, month-end close and optimization answer `202` with a `Location` header to `GET /jobs/{jobId}`.

## Configuration

| Property | Meaning | Default |
| --- | --- | --- |
| `bpp.plan.max-lines-per-request` | Most lines in one batch of plan figures | `5000` |
| `bpp.integration.chunk-size` | Chunk size of the load job | `500` |
| `bpp.integration.sources.<source>.mode` | `file`, `http` or `disabled` | `disabled` |
| `bpp.integration.sources.<source>.inbox-dir` | Inbox folder in file mode | none |
| `bpp.integration.sources.<source>.base-url` | Base address in HTTP mode | none |
| `bpp.integration.sources.<source>.cron` | Cron expression of the scheduled load | none (not scheduled) |
| `bpp.deployment.optimizer.mode` | `greedy` or `http` | `greedy` |
| `bpp.deployment.optimizer.base-url` | Base address in HTTP mode | none |

`<source>` is one of `ops`, `cargo`, `finance`, `crm`, `market`.

| Profile | Use | Database | Authentication |
| --- | --- | --- | --- |
| `local` | Developer machine | PostgreSQL from `compose.yaml` | HS256 tokens signed with `BPP_LOCAL_JWT_SECRET` |
| `test` | Automated tests | Testcontainers | Keys made by the tests |
| (default) | Production | `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Issuer from `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUERURI` |

Secrets come from environment variables only. The default password of the local database in `compose.yaml` is the one exception. Without an issuer the default profile does not start.

## Rules the code must keep

The full list of invariants (`INV-…`, 35 rules) is in `docs/02-domain-model.md` and `docs/05-integration-batch.md`. Every rule has tests whose names start with the rule number. The ones that matter most:

- A confirmed plan version and its figures are never changed or deleted. The application checks this and database triggers check it again.
- Actuals and snapshots of a month that is closing or closed do not change.
- Amounts, quantities and rates use `BigDecimal` and `Money`, never `float` or `double`. Rounding is `HALF_UP`.
- USD conversion rounds each line to 2 decimals and then sums. It never sums first.
- Loads are idempotent. A record with the same source key overwrites only when the source's update time is newer.
- A KPI that would divide by zero is `null`, not an error. KPIs come from account totals, never from an average of ratios.

## Tests

`./gradlew build` runs 810 tests. One of them, a performance check, is skipped unless `BPP_PERF=true` is set.

- Golden values: the data of January 2027 gives 17 variance rows and 18 KPI values that match `docs/06-testing.md` to the string, before and after the month is closed.
- Contract: responses are compared with `docs/openapi.yaml` in the tests.
- Database: integration tests run on PostgreSQL 19 in Testcontainers, not on an in-memory database.
- Concurrency: competing requests (confirm against line input, copy against delete, two loads of one feed) are held and released in a fixed order, with lock waits read from `pg_stat_activity`.
- HTTP modes and the default profile: a second application context points the HTTP source and optimizer adapters at a local fake server and validates JWTs against a fake issuer.

## Documentation

The design documents are written in Korean.

| Path | Content |
| --- | --- |
| `docs/00-context.md` | Background, facts and assumptions, glossary |
| `docs/01-architecture.md` | Modules, allowed dependencies, security, error responses, settings |
| `docs/02-domain-model.md` | Entities, invariants (`INV-…`), formulas |
| `docs/03-database.md` | Tables, rules the database enforces, read model, migrations |
| `docs/04-api.md`, `docs/openapi.yaml` | API rules and the contract |
| `docs/05-integration-batch.md` | Inbound contract, load procedure, month-end close, optimizer integration |
| `docs/06-testing.md` | Test strategy and golden values |
| `docs/07-milestones.md` | Milestones M0 to M6 with their completion conditions |
| `docs/adr/` | Four architecture decision records |
| `docs/sql/` | Reference SQL for the variance query and the actual upsert |
| `docs/diagrams.html` | The six diagrams of the documents in one page. Open it in a browser |

## How it was built

The repository started as a starter kit: the design documents above and instruction files for Claude Code (`CLAUDE.md`, `.claude/rules/`, a `/milestone` skill). The first commit is that kit. Claude Code then implemented the code from the documents one milestone at a time, M0 to M6. Each step was finished only after `./gradlew build` passed, and where the code had to differ from the design, the document was changed first.

## Scope and known limits

Out of scope: a UI, creating bookings, shipping documents or accounting entries, a real optimization solver, reopening a closed month, multiple companies.

Known limits:

- The HTTP formats of the source feeds and the optimizer are contracts this project defined for itself (`docs/05-integration-batch.md`). They have not been matched against real systems.
- The trade of an actual record is not compared with the trade of the voyage it refers to.
- Row triggers do not fire on `TRUNCATE`, so a database account that may truncate can bypass the guards on confirmed versions.
- Flyway warns that PostgreSQL 19 is newer than the latest version it has verified (18). The migrations run.

## What changed from the first design

| Item | First design | This project |
| --- | --- | --- |
| Month-end close | Four Spring Batch steps | One transaction. The rows are few and atomicity matters more |
| Modules | 6 | 8. Value types (`shared`) and the common base (`platform`) are separate |
| Cost types | Four `sealed` types | Account data (cost class `VOYAGE` or `VESSEL`). `sealed` is used for value kinds and ingest outcomes |
| Per-day KPI | One daily result | Daily result (`RESULT_PER_DAY`) and TCE (`TCE_PER_DAY`) are separate |
| CRM integration | An inbound source | Left out of the first scope. The model has no customer-level figures |
| Database | PostgreSQL, version open | PostgreSQL 19 |

## References

- Claude Code: [CLAUDE.md and rules](https://code.claude.com/docs/en/memory), [permissions](https://code.claude.com/docs/en/permissions), [settings](https://code.claude.com/docs/en/settings), [skills](https://code.claude.com/docs/en/skills)
- Spring Boot 4.2.0: [system requirements](https://docs.spring.io/spring-boot/4.2/system-requirements.html), [starters](https://docs.spring.io/spring-boot/4.2/reference/using/build-systems.html), [Gradle dependency management](https://docs.spring.io/spring-boot/gradle-plugin/managing-dependencies.html)
- [Gradle 9.8.0 release notes](https://docs.gradle.org/9.8.0/release-notes.html)
- [Spring Modulith 2.2 RC1 announcement](https://spring.io/blog/2026/10/23/spring-modulith-2-2-rc1-2-1-2-2-0-9-and-1-4-14-released/)
- [PostgreSQL 19 release announcement](https://postgresql.org/about/news/postgresql-19-released-3449)
- [Testcontainers PostgreSQL module](https://central.sonatype.com/artifact/org.testcontainers/testcontainers-postgresql)

## License

[MIT](LICENSE)
