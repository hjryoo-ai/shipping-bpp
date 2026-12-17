# 05. 연계, 적재, 월 마감

원천 시스템의 실제 API는 알 수 없다. 그래서 이 프로젝트가 **표준 수신 계약**을 정의하고, 어댑터가 원천의 형식을 이 계약으로 바꿔 넘긴다. 실제 시스템이 정해지면 어댑터만 새로 쓴다.

## 1. 원천과 피드

| 원천 | 피드 | 내용 | 반영 대상 |
| --- | --- | --- | --- |
| `OPS` (운항) | `VOYAGES` | 항차 일정과 상태 | `voyage` |
| `OPS` (운항) | `ACTUALS` | 항차 일수 `DAYS_VOYAGE`, 공급 선복 `CAP_CEU` | `actual_line` |
| `CARGO` (예약·화물) | `ACTUALS` | 물동량 `VOL_CEU`, 수입 `REV_*` | `actual_line` |
| `FINANCE` (재무 AR·AP) | `ACTUALS` | 비용 `COST_*` | `actual_line` |
| `MARKET` (시장 데이터) | `FX_RATES` | 환율 | `fx_rate` |
| `CRM` | 없음 | 1차 범위에서는 받지 않는다. 식별자만 예약 | |

원천이 자기 범위 밖의 계정을 보내도 막지 않는다. 표의 "내용"은 기대하는 구성이지 검증 규칙이 아니다.

## 2. 표준 수신 계약

레코드는 JSON 객체다. 모든 레코드에 `sourceKey`(원천 안에서 유일)와 `updatedAt`(원천의 최종 수정 시각, UTC)이 있다.

### `VOYAGES`

```json
{
  "sourceKey": "V-2027-0001",
  "updatedAt": "2027-01-05T03:00:00Z",
  "deleted": false,
  "voyageNo": "EU2701A",
  "vesselImoNumber": "9000001",
  "tradeCode": "KR-EU",
  "loadPort": "KRPTK",
  "dischargePort": "DEBRV",
  "departureDate": "2027-01-06",
  "arrivalDate": "2027-02-05",
  "status": "SAILING"
}
```

### `ACTUALS`

```json
{
  "sourceKey": "c-eu-vol-1",
  "updatedAt": "2027-02-02T00:00:00Z",
  "deleted": false,
  "period": "2027-01",
  "tradeCode": "KR-EU",
  "voyageNo": null,
  "accountCode": "VOL_CEU",
  "value": "5900",
  "currency": null
}
```

### `FX_RATES`

```json
{
  "sourceKey": "FY2027-BUDGET/2027-01/EUR",
  "updatedAt": "2026-12-01T00:00:00Z",
  "fxRateSetCode": "FY2027-BUDGET",
  "period": "2027-01",
  "currency": "EUR",
  "rateToUsd": "1.10000000"
}
```

### 대조값

배치마다 원천이 대조값을 함께 준다.

```json
{ "recordCount": 5, "valueTotal": "16843800" }
```

| 피드 | `valueTotal`의 뜻 |
| --- | --- |
| `ACTUALS` | 모든 레코드의 `value` 합. 통화와 단위를 가리지 않는 단순 합 |
| `FX_RATES` | 모든 레코드의 `rateToUsd` 합 |
| `VOYAGES` | `null`. 건수만 대조 |

## 3. 포트와 어댑터

`integration` 모듈 안의 포트다. 원천 하나에 구현 하나를 둔다.

```java
public interface SourceFeedClient {
    SourceSystem source();
    Set<Feed> feeds();
    FeedPage fetch(Feed feed, String cursor);
}

public record FeedPage(List<String> rawRecords, FeedControl control, String nextCursor) {}
public record FeedControl(int recordCount, BigDecimal valueTotal) {}
```

- `rawRecords`는 레코드별 JSON 문자열이다. 파싱은 스테이징 뒤에 한다. 형식이 깨진 레코드도 원본은 남는다.
- `cursor`는 직전 성공 적재가 남긴 값이다(`feed_cursor`). 처음에는 `null`.
- 구현은 `bpp.integration.sources.<source>.mode`로 고른다.

### 파일 모드 (`file`)

개발, 시연, 테스트에 쓴다.

```text
<inbox-dir>/
└── actuals/
    ├── 2027-02-02-cargo.jsonl       한 줄에 레코드 하나
    ├── 2027-02-02-cargo.ctl.json    대조값
    ├── done/                        반영이 끝난 파일
    └── failed/                      대사 실패 또는 오류 파일
```

- 피드 이름의 소문자가 폴더 이름이다: `voyages`, `actuals`, `fx_rates`.
- 파일 하나가 적재 배치 하나다. 파일 이름 오름차순으로 한 번에 하나씩 처리한다.
- `.ctl.json`이 없는 `.jsonl`은 아직 쓰는 중으로 보고 건너뛴다.
- 커서는 쓰지 않는다. 처리한 파일을 `done/`이나 `failed/`로 옮기는 것이 진행 표시다.

### HTTP 모드 (`http`)

```http
GET {base-url}/feeds/{feed}?cursor={cursor}
```

```json
{ "records": [ { "sourceKey": "…" } ], "control": { "recordCount": 1, "valueTotal": "5900" }, "nextCursor": "abc123" }
```

- 클라이언트는 HTTP 인터페이스(`@HttpExchange`)로 선언하고 `RestClient` 위에서 만든다.
- 연결 제한 시간 2초, 읽기 제한 시간 30초.
- 5xx와 입출력 오류만 최대 3회 다시 시도한다. 간격은 1초, 2초, 4초. 4xx는 다시 시도하지 않는다.
- 재시도는 Spring Framework 7에 내장된 재시도 지원을 먼저 검토하고, 맞지 않으면 반복문으로 구현한다. 재시도용 라이브러리를 새로 더하지 않는다.
- 이 응답 형식은 이 프로젝트가 정한 것이다. 실제 원천의 API가 다르면 어댑터 안에서 이 형식으로 바꾼다.

## 4. 적재 절차

```mermaid
sequenceDiagram
    autonumber
    participant T as 트리거
    participant J as JobService
    participant L as 적재 작업
    participant C as SourceFeedClient
    participant S as 스테이징
    participant B as 업무 모듈 API
    T->>J: 적재 제출 (원천, 피드)
    J->>L: 실행
    L->>C: fetch(피드, 커서)
    C-->>L: 레코드, 대조값, 다음 커서
    L->>S: 원본 저장 (RECEIVED), 배치 STAGED
    L->>L: 대사 (건수와 합계)
    alt 대사 실패
        L->>S: 배치 RECON_FAILED
    else 대사 성공
        loop 500건 청크
            L->>B: ingest(레코드)
            B-->>L: Applied, Skipped 또는 Rejected
            L->>S: 건별 결과 기록
        end
        L->>S: 배치 APPLIED, 커서 저장
    end
```

배치 상태: `RECEIVING` → `STAGED` → `APPLIED`. 실패하면 `RECON_FAILED`(대사 불일치) 또는 `FAILED`(그 밖의 오류).

### 규칙

- **INV-L1** 대사가 맞지 않으면 한 건도 반영하지 않는다. 받은 건수가 `recordCount`와 같고, 받은 값의 합이 `valueTotal`과 정확히 같아야 한다.
- **INV-L2** 같은 (원천, 피드)의 적재는 동시에 하나만 돈다. 진행 중인 배치가 있으면 새 요청은 `409 load-in-progress`.
- **INV-L3** 한 배치 안에 `sourceKey`가 같은 레코드가 여럿이면 `updatedAt`이 가장 최신인 것만 스테이징한다. 건수와 합계의 대사는 받은 원본 전체로 한다.
- **INV-L4** 형식이 깨졌거나 필수 값이 없는 레코드는 `REJECTED`(사유 `INVALID_PAYLOAD`)로 남기고 나머지는 계속 처리한다. 한 건의 실패가 배치를 멈추지 않는다.
- **INV-L5** 적재를 다시 돌려도 결과가 같다. 이미 반영된 레코드는 INV-A1에 따라 `SKIPPED`가 된다.
- **INV-L6** 커서는 배치가 `APPLIED`가 된 뒤에만 저장한다.

### 반영

레코드는 소유 모듈의 공개 API로 넘긴다. `integration`은 업무 테이블에 직접 쓰지 않는다.

| 피드 | 호출하는 API | 반환 |
| --- | --- | --- |
| `VOYAGES` | `voyage.VoyageIngestion.ingest(VoyageRecord)` | `IngestOutcome` |
| `ACTUALS` | `performance.ActualIngestion.ingest(ActualRecord, loadBatchId)` | `IngestOutcome` |
| `FX_RATES` | `masterdata.FxRateIngestion.ingest(FxRateRecord)` | `IngestOutcome` |

- `IngestOutcome`과 `RejectReason`은 `shared` 모듈에 둔다.
- `FX_RATES`에서 환율표 코드를 모르면 `UNKNOWN_REFERENCE`, 환율표가 `locked`면 `INVALID_PAYLOAD`(상세에 "rate set locked")로 거부한다.
- 적재 작업은 Spring Batch의 잡으로 구현한다. 스텝은 수신·스테이징, 대사, 반영의 셋이다. 반영 스텝은 `RECEIVED` 상태의 스테이징 레코드만 읽으므로 중간에 실패해도 다시 시작할 수 있다.
- Spring Batch 6의 API는 5와 다르다. 예전 예제를 옮기지 말고 현재 참조 문서를 확인하고 쓴다.

### 실행 방법

- 수동: `POST /integration/loads`.
- 정기: `bpp.integration.sources.<source>.cron`에 cron 식이 있으면 그 원천의 모든 피드를 순서대로 적재한다. 기본값은 없음(정기 실행 안 함).
- 여러 원천을 한꺼번에 돌릴 때는 원천별 작업을 가상 스레드로 동시에 실행한다. 같은 원천의 피드는 `VOYAGES` 다음에 `ACTUALS` 순서로 실행한다. 실적이 항차를 가리키기 때문이다.
- 인스턴스가 하나라고 가정한다. 여러 인스턴스에서 스케줄이 겹치는 문제는 범위 밖이다.

## 5. 월 마감

마감은 Spring Batch를 쓰지 않는다. 스냅샷 저장과 상태 변경을 **한 트랜잭션**으로 처리한다. 대상이 월 × 항로 × 계정이어서 줄 수가 적고, 원자성이 더 중요하기 때문이다.

```mermaid
flowchart TD
    start(["POST /closings/yyyy-MM"]) --> pre{"선행 조건<br/>INV-C1 ~ INV-C5"}
    pre -- 위반 --> err["409 또는 422 응답"]
    pre -- 통과 --> closing["period_close = CLOSING<br/>작업 제출, 202 응답"]
    closing --> tx["한 트랜잭션<br/>1. close_variance 저장<br/>2. close_kpi 저장 (항로별, 전체)<br/>3. period_close = CLOSED<br/>4. 감사 로그"]
    tx -- 성공 --> done(["작업 SUCCEEDED"])
    tx -- 실패 --> undo["period_close 줄 삭제<br/>월을 다시 연다"]
    undo --> failed(["작업 FAILED"])
```

- 선행 조건은 요청을 받을 때 한 번, 작업이 트랜잭션을 시작할 때 한 번 더 확인한다.
- `CLOSING`으로 바꾸는 것은 짧은 별도 트랜잭션이다. 이 시점부터 그 월의 실적 적재가 막힌다(INV-C6).
- `close_variance`에는 `docs/sql/variance.sql`의 결과를 그대로 넣는다. `MONEY` 계정은 USD 값이다.
- `close_kpi`에는 항로마다 6개 지표와 전체(`trade_id`가 `null`) 6개 지표를 넣는다. 값은 `KpiCalculator`로 계산한다.
- 마감된 월의 차이와 지표 조회는 이 두 테이블에서 읽는다(INV-C7). 조회 범위에 열린 월과 닫힌 월이 섞이면 월별로 출처를 나눈다.

## 6. 최적화 엔진 연계

`deployment.DeploymentOptimizer` 포트의 HTTP 구현(`HttpDeploymentOptimizer`)은 `integration` 모듈에 둔다. 계약은 이 프로젝트가 정한다.

```http
POST {base-url}/deployment/solve
Content-Type: application/json
```

```json
{
  "periods": [ { "period": "2027-04", "days": 30 } ],
  "vessels": [ { "imoNumber": "9000011", "capacityCeu": 6000 }, { "imoNumber": "9000012", "capacityCeu": 5000 } ],
  "trades": [ { "code": "T1", "roundVoyageDays": 30 }, { "code": "T2", "roundVoyageDays": 15 } ],
  "demand": [
    { "period": "2027-04", "tradeCode": "T1", "volumeCeu": "9000", "marginPerCeu": "500.00" },
    { "period": "2027-04", "tradeCode": "T2", "volumeCeu": "8000", "marginPerCeu": "300.00" }
  ]
}
```

```json
{
  "assignments": [
    { "period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T1", "voyages": "1.00" },
    { "period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T1", "voyages": "0.60" },
    { "period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T2", "voyages": "0.80" }
  ],
  "objective": "5700000.00"
}
```

- 읽기 제한 시간 120초. 다시 시도하지 않는다.
- 응답을 저장하기 전에 INV-D1을 검증한다. 어기면 저장하지 않고 작업을 `FAILED`로 끝낸다. 외부 계산 결과를 믿지 않는다.
- `bpp.deployment.optimizer.mode=greedy`(기본값)면 외부 호출 없이 `GreedyDeploymentOptimizer`를 쓴다.
