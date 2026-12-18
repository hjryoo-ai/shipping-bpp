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
    boolean usesCursor();
    Optional<FeedPage> fetch(Feed feed, String cursor);
    void complete(Feed feed, FeedPage page, LoadStatus status);
}

public record FeedPage(List<String> rawRecords, FeedControl control, String nextCursor, String origin) {}
public record FeedControl(int recordCount, BigDecimal valueTotal) {}
```

- `rawRecords`는 레코드별 JSON 문자열이다. 업무 `record`로의 변환은 스테이징 뒤에 한다. 형식이 깨진 레코드도 원본은 남는다(4절 "스테이징").
- `cursor`는 직전 성공 적재가 남긴 값이다(`feed_cursor`). 처음에는 `null`.
- `fetch`는 받을 것이 없으면 빈 `Optional`이다. 이때는 배치를 만들지 않는다.
- `usesCursor`는 커서로 페이지를 넘기는지다(파일 `false`, HTTP `true`). 적재가 다음 페이지를 받을지 정할 때 쓴다(4절 "적재 한 번의 범위").
- `control`은 대조값을 읽을 수 없으면 `null`이다. 그 배치는 대사 실패(`RECON_FAILED`)가 된다.
- `origin`은 페이지가 어디서 왔는지 사람이 읽을 수 있는 설명이다(파일 이름, 요청 주소). 로그에만 쓴다.
- `complete`는 페이지 하나의 배치가 끝난 뒤(`APPLIED`, `RECON_FAILED`, `FAILED`) 한 번 부른다. 파일 모드는 여기서 파일을 옮긴다. HTTP 모드는 할 일이 없다(커서는 적재 작업이 저장한다).
- 구현은 `bpp.integration.sources.<source>.mode`로 고른다. `disabled`인 원천에는 구현이 없다.
- 2026-12-18(M3): `fetch`의 반환을 `Optional`로 바꾸고 `usesCursor`, `complete`, `origin`을 더했다. 파일 모드가 처리 결과에 따라 파일을 옮기려면 결과를 어댑터에 알릴 길이 있어야 하고, 파일이 없는 경우를 배치 없이 끝내야 하기 때문이다.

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
- 원천의 `inbox-dir` 아래에 피드 폴더가 있다. 예: `bpp.integration.sources.cargo.inbox-dir=/var/bpp/inbox/cargo`이면 실적 파일은 `/var/bpp/inbox/cargo/actuals/`.
- `fetch` 한 번이 파일 하나를 읽는다. 처리할 파일이 없으면(폴더가 없거나 `.ctl.json`이 있는 `.jsonl`이 없음) 빈 결과다.
- `.jsonl`은 UTF-8로 읽는다(잘못된 바이트는 U+FFFD로 바뀌고, 그 줄은 형식이 깨진 레코드가 된다). 줄 끝의 `\r`은 뗀다. 공백뿐인 줄은 레코드가 아니다.
- `.ctl.json`이 대조값 형식(2절)으로 읽히지 않으면 `control`은 `null`이다.
- `complete`: `APPLIED`면 `.jsonl`과 `.ctl.json`을 `done/`으로, `RECON_FAILED`나 `FAILED`면 `failed/`로 옮긴다. 같은 이름의 파일이 이미 있으면 덮어쓴다. 프로세스가 배치 도중에 죽으면 `complete`가 불리지 않으므로 파일은 제자리에 남고 다음 적재가 다시 읽는다.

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
- 재시도는 Spring Framework 7의 `org.springframework.core.retry.RetryTemplate`으로 한다. `RetryPolicy`의 조건은 `HttpServerErrorException`(5xx)과 `ResourceAccessException`(입출력 오류, 제한 시간 초과 포함)이고, 대기는 `ExponentialBackOff`(처음 1초, 배수 2, 최대 재시도 3회)다. 대기 전략(`BackOff`)은 생성자로 받아 테스트가 실제로 기다리지 않게 바꿔 끼운다.
- 재시도를 다 써도 실패하거나 4xx이거나 응답 본문이 이 형식이 아니면 `fetch`가 예외를 던진다. 배치는 만들어지지 않고 적재 작업이 `FAILED`가 된다(4절).
- 이 예외의 메시지는 작업의 `errorMessage`로 나가므로(`docs/01-architecture.md` 5절 "작업의 실패 사유") 요청 경로(`GET /feeds/{feed}`), 시도 횟수, 그리고 HTTP 상태 코드(응답이 있었을 때, 예: `500 Internal Server Error`) 또는 예외 종류(입출력 오류일 때, 예: `I/O error (HttpTimeoutException)`)만으로 만든다. 예: `GET /feeds/ACTUALS failed after 4 attempt(s): 503 Service Unavailable`. 기준 주소, 커서 값, 응답 본문, 하위 예외의 메시지는 넣지 않는다. 하위 예외는 `cause`로 연결해 로그에서 본다.
- 4xx와 5xx 응답은 어댑터의 상태 처리기가 `HttpClientErrorException`, `HttpServerErrorException`으로 바꾼다. 이 예외의 메시지는 상태 코드와 요청 경로뿐이고 응답 본문을 담지 않는다. Spring의 기본 처리기는 메시지에 요청 주소 전체와 응답 본문 전체를 넣으므로, 그대로 두면 스택 트레이스를 남길 때 응답 본문 전체가 로그에 실린다.
- `{feed}`는 피드 이름 그대로다(`ACTUALS`). `cursor`가 `null`이면 쿼리 파라미터를 보내지 않는다.
- `nextCursor`가 200자를 넘으면(`feed_cursor.cursor_value`) 형식 오류다.
- `fetch` 한 번이 페이지 하나다. `records`가 비어 있으면 빈 결과로 보고 배치를 만들지 않는다(그 응답의 `nextCursor`도 저장하지 않는다).
- `records`의 각 항목은 JSON 문자열로 다시 써서 `rawRecords`로 넘긴다. `control`이 없거나 형식이 다르면 `null`이다.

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

**재시작 뒤 정리.** 애플리케이션이 시작할 때 `RECEIVING`이나 `STAGED`로 남은 배치는 앞 프로세스의 것이고 이어서 끝낼 주체가 없다. `integration` 모듈이 시작할 때 이 배치를 모두 `FAILED`로 바꾸고 `finished_at`을 정리한 시각으로 둔다(`docs/01-architecture.md` 5절의 표). 커서는 저장하지 않는다(INV-L6). 파일 모드에서는 그 파일이 `done/`이나 `failed/`로 옮겨지지 않았으므로 다음 적재가 새 배치로 다시 읽고, 이미 반영된 레코드는 INV-A1에 따라 `SKIPPED`가 된다(INV-L5). 이 정리가 없으면 남은 배치가 INV-L2(동시 적재 거부)와 INV-C4(마감 선행 조건)를 영원히 막는다.

### 구현 결정 (M3)

문서의 다른 규칙에서 바로 나오지 않아 M3에서 정한 것이다.

**적재 한 번의 범위.** 적재 요청 하나(또는 정기 실행 하나)는 작업(`JobType.LOAD`) 하나이고, 그 안에서 피드를 순서대로 처리한다. 피드마다 `fetch`가 빈 결과를 줄 때까지 페이지를 하나씩 받아 페이지 하나를 배치 하나로 끝까지 처리한다. 파일 모드(`usesCursor` = `false`)에서는 준비된 파일을 이름 오름차순으로 모두 처리한다(`complete`가 파일을 옮기므로 끝이 있다). HTTP 모드(`usesCursor` = `true`)에서는 `APPLIED`가 된 페이지의 `nextCursor`가 `null`이 아니고 이번에 보낸 커서와 다를 때만 그 커서로 다음 페이지를 받고, `records`가 비면 멈춘다. 배치가 `APPLIED`가 아니면(`RECON_FAILED`, `FAILED`) 그 자리에서 멈추고 남은 페이지와 피드는 다음 적재로 넘긴다. 항차가 대사에 실패했는데 그 항차를 가리키는 실적을 반영하지 않기 위해서다.

**작업 결과.** 작업 본문은 끝까지 돌면 `SUCCEEDED`이고 `result`는 `{"loadBatchIds": [3, 4]}`(만든 배치 ID, 만든 순서. 처리할 것이 없었으면 빈 배열)다. `RECON_FAILED`는 업무상 결과이므로 작업은 `SUCCEEDED`이고, 배치의 상태는 `GET /integration/loads/{loadBatchId}`로 본다. 수신 실패(재시도 소진, 4xx, 형식 오류)와 배치 `FAILED`는 작업 `FAILED`이고 `errorMessage`에 배치 ID와 사유를 적는다(`Load batch 7 failed: 2 record(s) could not be applied`).

- 사유에는 이 모듈이 직접 만든 문구만 넣는다(`docs/01-architecture.md` 5절 "작업의 실패 사유"). 적재 작업이 던지는 `LoadFailedException`과 HTTP 어댑터의 수신 예외는 `UserVisibleMessage`를 구현한다.
- 수신 실패: `Fetching <source> <feed> failed: <사유>`. 사유는 어댑터의 예외가 `UserVisibleMessage`나 `DomainException`이면 그 메시지, 아니면 `unexpected error (<예외 종류>), see the server log`다(예: 파일 모드의 입출력 오류. 메시지에 파일 경로가 있다).
- 배치 `FAILED`의 사유: 반영되지 못한 레코드가 남으면 `N record(s) could not be applied`, 잡이 실패하면 그 예외에 같은 규칙을 적용한 문구(`unexpected error (DataIntegrityViolationException), see the server log`), 잡이 시작되지 않았으면 `the job did not run`.
- `complete`가 실패하면 `Load batch <id> ended <status> but the source could not be told: <사유>`이고 사유는 수신 실패와 같은 규칙이다.

**Spring Batch 잡.** 배치 하나가 잡 실행 하나다. 잡 이름은 `loadJob`, 식별 파라미터는 `loadBatchId` 하나다(배치 ID는 유일하므로 같은 잡 인스턴스가 두 번 생기지 않는다). 잡은 실행마다 새 스텝 객체로 만들어 `JobOperator.start(Job, JobParameters)`로 작업 스레드에서 동기 실행한다. 스텝은 셋이다.

1. `stage`(태스크릿): 받은 원본을 스테이징하고 배치를 `STAGED`로 바꾼다. 한 트랜잭션이다.
2. `reconcile`(태스크릿): 대사한다. 맞지 않으면 스텝의 종료 상태를 `RECON_FAILED`로 두고, 흐름 전이로 잡을 끝낸다. `apply`는 실행되지 않는다. 대사는 `stage`가 메모리에 남긴 정확한 값으로 한다(저장된 합계는 반올림될 수 있다).
3. `apply`(청크, 크기 `bpp.integration.chunk-size`): 반영한다.

배치 행은 잡을 시작하기 전에 `RECEIVING`으로 따로 커밋한다(잡 파라미터에 ID가 필요하다). 잡이 끝나면 작업이 결과를 보고 배치를 마무리한다(`APPLIED`, `RECON_FAILED` 또는 `FAILED`와 `finished_at`, `APPLIED`면 커서, 감사 로그를 한 트랜잭션으로). 모든 트랜잭션은 애플리케이션의 `transactionManager`(JPA)로 돈다. 잡 저장소도 같은 트랜잭션 관리자를 쓴다. `spring.batch.job.enabled=false`라서 시작할 때 잡이 자동으로 돌지 않는다.

**스테이징 (INV-L3, INV-L4).** 받은 줄마다 다음을 한다. `stg_record`의 열이 모두 `not null`이고 (`load_batch_id`, `source_key`)가 유일하므로 깨진 레코드도 그 안에 담는다.

| 받은 줄 | `source_key` | `source_updated_at` | `payload` | 상태 |
| --- | --- | --- | --- | --- |
| JSON 객체이고 `sourceKey`(1~100자 문자열)와 `updatedAt`(시각으로 읽힘)이 있음 | `sourceKey` | `updatedAt` | 그 객체 | `RECEIVED` |
| JSON 객체가 아님(문법 오류, 배열, 문자열 등) | `#<줄 번호>` | 배치 시작 시각 | 받은 줄 전체를 담은 JSON 문자열 | `REJECTED` `INVALID_PAYLOAD` |
| JSON 객체지만 `sourceKey`나 `updatedAt`이 없거나 읽히지 않음 | `#<줄 번호>` | 배치 시작 시각 | 그 객체 | `REJECTED` `INVALID_PAYLOAD` |

- 줄 번호는 페이지 안에서 1부터 센다. 원천 키 `#3`이 실제로 있으면 `#3#`처럼 `#`를 덧붙여 겹치지 않게 한다. 사유 상세에 무엇이 잘못됐는지 적는다(원본은 적지 않는다).
- PostgreSQL `jsonb`는 U+0000을 담지 못한다. U+0000이 든 줄은 형식이 깨진 레코드로 보고 U+0000을 U+FFFD로 바꾼 문자열로 담는다.
- `RECEIVED`가 될 레코드 가운데 `sourceKey`가 같은 것이 여럿이면 `updatedAt`이 가장 늦은 것만 스테이징한다. 같으면 뒤의 것이다. 버린 레코드는 저장하지 않는다(INV-L3).
- 스테이징에서는 `sourceKey`와 `updatedAt`만 읽는다. 업무 `record`로의 변환과 필수 값 검사는 반영 스텝이 한다.

**대사 (INV-L1).** 건수와 합계 모두 받은 원본 전체로 한다(중복 제거와 거부 전).

- 받은 건수는 `rawRecords`의 수(파일 모드에서는 공백뿐인 줄을 뺀 줄 수)다. `receivedCount`에 저장한다.
- 합계는 `ACTUALS`의 `value`, `FX_RATES`의 `rateToUsd`가 계약의 `Decimal` 형식 문자열일 때 그 값의 합이다. 값이 없거나 `null`(삭제 레코드), 숫자 타입, 형식이 다른 문자열, JSON 객체가 아닌 줄은 0으로 센다. 원천이 그 값을 합계에 넣었다면 대사가 실패해 드러난다. `stagedTotal`에 저장한다.
- `VOYAGES`는 건수만 본다. 대조값의 `valueTotal`은 저장만 하고 비교하지 않는다.
- `ACTUALS`, `FX_RATES`에서 대조값이 없거나(`control`이 `null`) `valueTotal`이 `null`이면 대사 실패다.
- 비교는 `compareTo`로 정확히 한다. `control_total`과 `staged_total` 열은 `numeric(19,4)`라 저장할 때 소수 4자리로 반올림될 수 있지만(환율 합계), 비교는 저장 전의 값으로 한다. 응답에서는 저장된 값을 뒤의 0을 떼고 쓴다(`"16843800"`).
- 대사가 실패하면 배치는 `RECON_FAILED`, `finished_at`이 정해지고, 반영 API는 한 번도 불리지 않는다. 스테이징 레코드는 `RECEIVED`(스테이징에서 거부된 것은 `REJECTED`)로 남는다.

**반영 (INV-L4, INV-L5).** 반영 스텝은 배치가 `STAGED`일 때 그 배치의 `RECEIVED` 레코드만 `id` 오름차순으로, 직전에 읽은 `id`보다 큰 것을 청크 크기만큼씩 읽는다(키 기준 읽기. 처리하면서 상태가 바뀌므로 오프셋을 쓰지 않는다).

- 레코드마다 `payload`를 애플리케이션의 `JsonMapper`로 업무 `record`로 바꾼다. 모르는 필드는 무시한다. 바꿀 수 없으면 `REJECTED` `INVALID_PAYLOAD`(상세는 어느 필드가 왜 안 읽혔는지)다. 상세는 `<필드 경로>: <기대 형식>`(예: `value: must be a decimal number written as a JSON string`)으로 이 모듈이 만든 문구다. 상세는 `GET /integration/loads/{loadBatchId}`로 나가므로 Jackson 예외의 원문(받은 값, 자바 클래스 이름)을 넣지 않는다.
- 바꾼 `record`를 반영 API에 넘기고 결과(`APPLIED`, `SKIPPED`, `REJECTED`와 사유·상세)를 `stg_record`에 남긴다. 청크가 끝날 때 배치의 건수(`appliedCount`, `skippedCount`, `rejectedCount`)를 더한다. 같은 트랜잭션이다. 스테이징에서 거부된 레코드는 `stage` 스텝이 `rejectedCount`에 넣는다. 그래서 `appliedCount + skippedCount + rejectedCount`는 스테이징된 레코드 수이고, 중복이 있으면 `receivedCount`보다 작다.
- 반영 API가 예상 밖의 예외를 던지면(savepoint는 이미 되돌려졌다) 그 레코드는 `RECEIVED`로 남기고 로그에 `sourceKey`와 예외 종류만 남긴 뒤 다음 레코드를 계속한다. 반영 스텝이 끝났을 때 `RECEIVED`가 하나라도 남아 있으면 배치는 `FAILED`이고 커서를 저장하지 않는다. 다시 적재하면 같은 레코드를 새 배치로 받고, 이미 반영된 레코드는 `SKIPPED`가 된다(INV-L5).
- 반영 스텝 자체가 실패하면(우리 쪽 SQL 오류 등) 그 청크는 되돌려지고 배치는 `FAILED`다.

**동시 실행 (INV-L2).** 제출할 때 (원천, 피드) 점유를 메모리에서 원자적으로 잡는다(`ConcurrentHashMap`). 인스턴스가 하나라는 가정 위의 판정이다.

- 점유는 작업을 `job`에 `QUEUED`로 쓰기 전에 잡고, 작업 본문이 끝날 때 놓는다. 그래서 아직 시작하지 않은(`QUEUED`) 적재도 진행 중이다. 점유하지 못하면 `409 load-in-progress`다.
- 제출 트랜잭션이 롤백되면(작업이 생기지 않으면) 점유를 바로 놓는다. 점유한 작업이 이미 끝났는데(`SUCCEEDED`/`FAILED`) 점유가 남아 있으면(작업이 시작되지 못한 경우) 다음 요청이 가져간다.
- 정기 실행은 원천의 모든 피드를 한꺼번에 점유한다. 하나라도 점유돼 있으면 그 회차는 건너뛰고 경고 로그를 남긴다.
- DB는 부분 유일 인덱스 `uq_load_batch_active`로 같은 (원천, 피드)의 `RECEIVING`/`STAGED` 배치를 하나로 막는다(V3).

**요청의 검증 (`POST /integration/loads`).** 검증 순서는 형식, 조합, 설정이다. 모두 `400 validation-failed`다.

| 경우 | `pointer` | 메시지 |
| --- | --- | --- |
| `source`나 `feed`가 없거나 목록에 없는 값 | 그 필드 | 형식 오류 메시지 |
| 1절의 표에 없는 조합(`CRM`의 모든 피드, `OPS`의 `FX_RATES` 등) | `feed` | `CRM does not send VOYAGES` |
| 원천의 `mode`가 `disabled` | `source` | `Source MARKET is disabled` |

**정기 실행.** `bpp.integration.sources.<source>.cron`이 있는 원천마다 cron 작업을 하나 등록한다(`@EnableScheduling` + `SchedulingConfigurer`). 회차마다 그 원천의 피드 전체(1절 표의 순서: `VOYAGES` 다음 `ACTUALS`)를 작업 하나로 제출한다. 요청자는 `scheduler`다. 원천마다 작업이 따로이므로 작업 실행기의 가상 스레드에서 동시에 돈다. `disabled`인 원천은 cron이 있어도 등록하지 않는다.

**기록.**

- 로그 MDC: 작업 ID(`jobId`, 작업 실행기가 넣음)와 배치 ID(`loadBatchId`). 원본 페이로드는 로그에 남기지 않는다. 거부와 예외는 `sourceKey`, 사유, 예외 종류만 남긴다.
- 지표: `bpp.load.records`(태그 `source`, `feed`, `outcome` = `APPLIED`, `SKIPPED`, `REJECTED`. 스테이징에서 거부된 것 포함), `bpp.load.reconciliation.failures`(태그 `source`, `feed`).
- 감사 로그: 배치가 끝날 때(`APPLIED`, `RECON_FAILED`, `FAILED`) 그 상태 변경과 같은 트랜잭션에서 `entity_type` `load_batch`, `action` `LOAD_BATCH_FINISHED`, `entity_id` 배치 ID, `actor` 작업 요청자, `detail`에 `source`, `feed`, `status`, `jobId`, 네 건수를 남긴다.

**공개 타입.** `integration`은 다른 모듈에 공개하는 타입이 없다(업무 모듈은 `integration`을 모른다). 포트와 어댑터, 서비스는 모두 `internal` 아래에 있다. 업무 모듈이 공개한 포트(`performance.CloseBlockingLoads`, 5절)는 `internal` 아래의 클래스가 구현한다.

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
| `VOYAGES` | `voyage.VoyageIngestion.ingest(sourceSystem, VoyageRecord)` | `IngestOutcome` |
| `ACTUALS` | `performance.ActualIngestion.ingest(sourceSystem, ActualRecord, loadBatchId)` | `IngestOutcome` |
| `FX_RATES` | `masterdata.FxRateIngestion.ingest(FxRateRecord)` | `IngestOutcome` |

- `IngestOutcome`과 `RejectReason`은 `shared` 모듈에 둔다.
- `sourceSystem`은 배치의 원천(`OPS`, `CARGO` 등)이다. JSON 레코드에는 없고, 업무 모듈은 `integration`의 `SourceSystem` 타입을 모르므로 `String`으로 받는다. `FX_RATES`는 원천 식별을 저장하지 않으므로 받지 않는다.
- `FX_RATES`에서 환율표 코드를 모르면 `UNKNOWN_REFERENCE`, 환율표가 `locked`면 `INVALID_PAYLOAD`(상세에 "rate set locked")로 거부한다.

### 반영 API

세 API에 공통인 계약:

- 레코드 `record`(`VoyageRecord`, `ActualRecord`, `FxRateRecord`)는 2절의 필드를 이름과 뜻 그대로 담는다. 시각은 `Instant`, 날짜는 `LocalDate`, 월은 `Period`, 소수는 `BigDecimal`이다. JSON이 이 타입으로 읽히지 않으면(깨진 형식) `integration`이 INV-L4에 따라 거부한다. 읽힌 뒤 필수 값이 `null`이거나 값이 규칙을 어기면 반영 API가 `REJECTED`로 돌려준다. 예외를 던지지 않는다.
- `deleted`가 없거나 `null`이면 `false`다. 삭제 레코드에서 필수인 값은 `sourceKey`와 `updatedAt`뿐이고 나머지 필드는 보지 않는다(실적의 `period`만 예외, 아래 표).
- 호출자의 트랜잭션에 참여한다. 트랜잭션이 없으면 레코드 하나마다 새 트랜잭션을 연다. 레코드 하나는 savepoint 안에서 처리한다(`docs/01-architecture.md` 6절). 그래서 한 건의 거부나 DB 오류가 같은 트랜잭션의 다른 레코드를 되돌리지 않는다.
- 사전 검사로 막을 수 없는 DB 오류(동시에 지워진 항차를 가리키는 실적, 실적이 연결된 항차의 삭제, 동시에 같은 `voyageNo`를 쓴 항차)는 savepoint를 되돌린 뒤 `REJECTED`로 돌려준다. 그 밖의 예상하지 못한 DB 오류는 savepoint를 되돌린 뒤 예외로 던진다. 이때도 호출자의 트랜잭션은 쓸 수 있는 상태로 남는다.
- 검사 순서는 아래 표의 위에서 아래다. 앞 검사에 걸리면 뒤 검사는 하지 않는다. 같은 단계에서 어긴 것이 여럿이면 `detail`에 모두 적는다.

`ActualIngestion` (`actual_line`):

| 순서 | 경우 | 결과 |
| --- | --- | --- |
| 1 | `sourceKey`, `updatedAt`이 없음. 삭제가 아니면 `period`, `tradeCode`, `accountCode`, `value`도 필수. `sourceKey` 100자 초과 | `REJECTED` `INVALID_PAYLOAD` |
| 2 | 레코드의 `period`, 또는 같은 원천 키로 저장된 줄의 월이 `CLOSING`이나 `CLOSED` (INV-A2). 삭제 레코드도 `period`가 있으면 본다 | `REJECTED` `PERIOD_CLOSED` |
| 3 | 저장된 줄의 `sourceUpdatedAt`이 레코드의 `updatedAt`과 같거나 더 최신 (INV-A1) | `SKIPPED` |
| 4 | 삭제인데 저장된 줄이 없음 (INV-A6) | `SKIPPED` |
| 5 | 삭제 (INV-A6) | 줄을 지우고 `APPLIED(inserted = false)` |
| 6 | 모르는 항로, 계정, `voyageNo` (INV-A3). `voyageNo`가 `null`이면 항차에 연결하지 않는다 | `REJECTED` `UNKNOWN_REFERENCE` |
| 7 | `MONEY` 계정인데 통화가 없거나 기본 소수 자리가 있는 ISO 4217 코드가 아님, 또는 수량 계정인데 통화가 있음 (INV-A4) | `REJECTED` `INVALID_CURRENCY` |
| 8 | 수량이 소수 4자리 초과, 또는 값이 `numeric(19,4)`에 들어가지 않음. 금액은 `Money`가 통화의 소수 자리로 `HALF_UP` 정규화한 뒤 본다(`docs/02-domain-model.md` 3절의 계획 수치와 같다). 음수는 받는다 (INV-A5) | `REJECTED` `INVALID_PAYLOAD` |
| 9 | `docs/sql/actual-upsert.sql` 실행. 새 줄 | `APPLIED(inserted = true)` |
| 9 | 같은 실행. 더 최신 시각으로 덮어씀. 다른 월, 항로, 계정, 항차로 옮기는 수정도 포함 | `APPLIED(inserted = false)` |
| - | 6을 통과한 항차가 쓰기 직전에 다른 트랜잭션에서 지워짐(외래 키 위반) | `REJECTED` `UNKNOWN_REFERENCE` |

- 삭제 알림을 기록해 두지 않는다(묘비 없음). 저장된 줄이 없는 삭제는 `SKIPPED`이므로, 그 뒤 다른 배치로 삭제보다 오래된 수정이 오면 새 줄로 반영된다. 같은 배치 안에서는 INV-L3이 최신 레코드만 남긴다.
- 레코드의 항로와 연결된 항차의 항로가 같은지는 보지 않는다(INV-A3은 참조가 있는지만 본다).

`VoyageIngestion` (`voyage`):

| 순서 | 경우 | 결과 |
| --- | --- | --- |
| 1 | `sourceKey`, `updatedAt`이 없음. 삭제가 아니면 `voyageNo`, `vesselImoNumber`, `tradeCode`, `departureDate`, `arrivalDate`, `status`도 필수. `status`가 `PLANNED`, `SAILING`, `COMPLETED`, `CANCELLED`가 아님. `arrivalDate < departureDate`. `voyageNo` 30자 또는 `sourceKey` 100자 초과 | `REJECTED` `INVALID_PAYLOAD` |
| 2 | 저장된 항차의 `sourceUpdatedAt`이 같거나 더 최신 | `SKIPPED` |
| 3 | 삭제인데 저장된 항차가 없음 | `SKIPPED` |
| 4 | 삭제 | 항차와 예상 채산을 지우고 `APPLIED(inserted = false)` |
| 4 | 삭제인데 실적 줄이 그 항차에 연결돼 있음(`actual_line.voyage_id` 외래 키 위반) | 지우지 않고 `REJECTED` `INVALID_PAYLOAD` |
| 5 | 모르는 IMO 번호, 항로 코드, UN/LOCODE. `loadPort`, `dischargePort`는 `null`이면 비워 둔다 | `REJECTED` `UNKNOWN_REFERENCE` |
| 6 | `voyageNo`를 다른 원천 키의 항차가 이미 쓰고 있음(`uq_voyage_no`). 동시에 쓴 경우의 유일 조건 위반도 같다 | `REJECTED` `INVALID_PAYLOAD` |
| 7 | 새 항차 | `APPLIED(inserted = true)` |
| 7 | 더 최신 시각으로 덮어씀. 같은 원천 키라면 `voyageNo`를 바꿀 수 있다 | `APPLIED(inserted = false)` |

- 멱등 규칙은 실적과 같다(INV-A1): (`sourceSystem`, `sourceKey`)가 같으면 `updatedAt`이 더 최신일 때만 덮어쓴다.
- `voyageNo`는 원천 키와 별개의 업무 키라서, 다른 원천 키가 같은 번호를 쓰면 어느 쪽이 맞는지 알 수 없다. 덮어쓰거나 옮기지 않고 거부한다. 원천이 번호를 서로 바꾸면(A가 B의 번호를 받고 B가 새 번호를 받음) 먼저 처리된 쪽이 거부되므로 다음 적재에서 다시 보내야 한다.
- 실적이 연결된 항차는 지울 수 없다. `voyage`는 `actual_line`을 읽을 수 없으므로(`performance`에 의존하지 않는다) 사전 검사 대신 외래 키 위반을 savepoint로 받아 거부한다. 먼저 그 실적을 지우거나 다른 항차로 옮겨야 한다.
- **항구는 적재가 만들지 않는다.** 항구는 `POST /ports`로 미리 등록한다. 반영 API는 모르는 항구를 자동으로 등록하지 않고, 등록되지 않은 UN/LOCODE를 가리키는 항차는 `UNKNOWN_REFERENCE`로 거부한다. 원천이 새 항구를 쓰기 시작하면 그 항구를 등록한 뒤 다음 적재에서 다시 보내야 한다.

`FxRateIngestion` (`fx_rate`):

| 순서 | 경우 | 결과 |
| --- | --- | --- |
| 1 | `sourceKey`, `updatedAt`, `fxRateSetCode`, `period`, `currency`, `rateToUsd` 중 하나라도 없음 | `REJECTED` `INVALID_PAYLOAD` |
| 2 | 환율표 코드를 모름 | `REJECTED` `UNKNOWN_REFERENCE` |
| 3 | 환율표가 `locked` (INV-M1) | `REJECTED` `INVALID_PAYLOAD`, 상세에 "rate set locked" |
| 4 | 통화가 ISO 4217 코드가 아님 | `REJECTED` `INVALID_CURRENCY` |
| 5 | `rateToUsd`가 0 이하, 소수 8자리 초과, 정수 11자리 초과 | `REJECTED` `INVALID_PAYLOAD` |
| 6 | 같은 (환율표, 월, 통화)에 같은 값이 이미 있음(`compareTo`로 비교) | `SKIPPED` |
| 7 | 없던 환율 | `APPLIED(inserted = true)` |
| 7 | 다른 값으로 덮어씀 | `APPLIED(inserted = false)` |

- `fx_rate`에는 원천 수정 시각이 없으므로 값으로 멱등을 판정한다. 같은 적재를 다시 돌리면 모두 `SKIPPED`다(INV-L5). 다른 배치로 더 오래된 값이 오면 덮어쓴다. 같은 배치 안에서는 INV-L3이 최신 레코드만 남긴다.
- 환율표 줄에 공유 잠금을 잡고 검사하므로, 계획 버전 확정(INV-P7)이 환율표를 잠그는 중에는 기다렸다가 잠긴 상태를 본다.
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
- **재시작 뒤 정리.** 애플리케이션이 시작할 때 `CLOSING`으로 남은 `period_close` 줄은 앞 프로세스의 마감이 끝나지 못한 것이다. `performance` 모듈이 시작할 때 이 줄을 지워 그 달을 다시 연다. 실패한 마감과 같은 처리다(INV-C6). 마감 작업 자체는 `platform`이 `FAILED`(`interrupted by restart`)로 바꾼다(`docs/01-architecture.md` 5절). 이 정리가 없으면 그 달의 실적 적재(INV-A2)와 마감이 영원히 막힌다.

### 적재 배치 포트 (INV-C4)

`performance`는 `integration`을 모르고(`docs/01-architecture.md` 3절), `load_batch`는 읽기 모델의 예외 목록(`docs/03-database.md` 4절)에 없다. 그래서 `performance`가 포트를 공개하고 `integration`이 구현한다(`deployment.DeploymentOptimizer`와 같은 방식).

```java
// performance 모듈 최상위 패키지
public interface CloseBlockingLoads {
    List<BlockingLoad> find();   // 배치 ID 순
}
public record BlockingLoad(long loadBatchId, String sourceSystem, String feed, String status) {}
```

- 구현은 `integration.internal`의 `LoadBatchCloseBlockers`다. 호출자의 트랜잭션에 참여한다.
- 돌려주는 배치: 상태가 `RECEIVING`이나 `STAGED`인 배치, 그리고 상태가 `RECON_FAILED`이면서 ID가 더 큰 같은 (원천, 피드)의 `APPLIED` 배치가 없는 배치. "그 뒤"는 배치 ID로 판단한다(ID는 만든 순서다. `started_at`은 같은 시각일 수 있다). `FAILED` 배치는 막지 않는다(재시작 정리가 만든 것 포함).
- `status`는 `RECEIVING`, `STAGED`, `RECON_FAILED` 중 하나다. `sourceSystem`과 `feed`는 이름 문자열이다(`CARGO`, `ACTUALS`).
- `errors`의 문구는 `performance`가 만든다: `load batch 7 (CARGO ACTUALS) is still STAGED`, `load batch 8 (FINANCE ACTUALS) failed reconciliation and no later FINANCE ACTUALS load was applied`.

### 구현 결정 (M5)

**흐름.**

1. 요청 검사(`docs/02-domain-model.md` 8절의 순서)는 읽기 전용 트랜잭션 하나다.
2. 통과하면 짧은 트랜잭션 하나에서 작업(`MONTH_END_CLOSE`, 파라미터 `period`, `planVersionId`)을 제출하고 `period_close`에 `CLOSING` 줄(`plan_version_id`, `job_id`)을 넣는다. 줄이 이미 있으면(동시 요청) 이 트랜잭션을 되돌리고 `409 period-closed`다. 작업 행도 함께 되돌려지므로 작업은 시작되지 않는다. 커밋되면 `202`다.
3. 작업 본문은 트랜잭션 **하나**에서 다음을 순서대로 한다. ① 자기 `CLOSING` 줄을 `select ... for update`로 잡는다. ② 선행 조건(INV-C2~C5)을 다시 확인한다. INV-C4의 재확인은 `CLOSING`이 커밋된 **뒤**, 스냅샷을 계산하기 **앞**이다. `CLOSING` 커밋 전에 시작한 적재는 배치 행(`RECEIVING`/`STAGED`)이 먼저 커밋돼 있으므로 여기서 걸리고, 커밋 뒤에 시작한 적재의 실적은 INV-A2로 거부된다. ③ 기준 SQL로 그 달 전체의 차이를 계산해 `close_variance`에 넣는다. ④ 같은 줄로 `KpiAggregation`의 항로별 지표와 전체 지표를 계산해 `close_kpi`에 넣는다. ⑤ `CLOSED`로 바꾸고 `closed_by`(작업 요청자), `closed_at`(`Clock`)을 쓴다. ⑥ 감사 로그.
4. 본문이 어떤 이유로든 실패하면 3의 트랜잭션은 되돌려지고(스냅샷이 남지 않는다), 새 트랜잭션에서 그 작업의 `CLOSING` 줄을 지운다. 작업은 `FAILED`다.

**작업의 실패 사유.** 선행 조건 재확인의 위반은 `ClosePreconditionsFailedException`을 그대로 던진다(`Period 2027-01 cannot be closed: load batch 7 (CARGO ACTUALS) is still STAGED`). 그 밖의 예외는 `UserVisibleMessage`를 구현한 예외로 감싸 `Month-end close of 2027-01 failed and the period was reopened: ` 뒤에 원래 예외에 `describe`를 적용한 문구를 붙인다(`unexpected error (DataIntegrityViolationException), see the server log`). 원래 예외는 `cause`로만 연결한다.

**작업 결과.** `{"period": "2027-01", "planVersionId": 1, "varianceRows": 17, "kpiRows": 18}`.

**기록.** 감사 로그는 ⑤와 같은 트랜잭션에서 `entity_type` `period_close`, `action` `PERIOD_CLOSED`, `entity_id` 월(`2027-01`), `actor` 작업 요청자, `detail`에 `planVersionId`, `jobId`, `varianceRows`, `kpiRows`다. 지표 `bpp.close.duration`은 작업 본문 하나의 시간(실패 시 재개방 포함)이고 태그는 `status`(`SUCCEEDED`, `FAILED`)다.

**`GET /closings/{period}`.** 줄이 없으면 `OPEN`이고 나머지 필드는 `null`이다. `CLOSING`이면 `planVersionId`만 있고 `closedBy`, `closedAt`은 `null`이다.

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
- 호출 실패와 INV-D1 위반의 작업 실패 사유는 `docs/01-architecture.md` 5절 "작업의 실패 사유"를 따른다. 사유는 상태 코드나 예외 종류, 어긴 규칙만으로 만들고 기준 주소와 응답 본문을 넣지 않는다. 4xx와 5xx 응답의 처리는 3절 HTTP 모드와 같다(응답 본문을 예외 메시지에 담지 않는다).
- `bpp.deployment.optimizer.mode=greedy`(기본값)면 외부 호출 없이 `GreedyDeploymentOptimizer`를 쓴다.

### 구현 결정 (M6)

- 클라이언트는 `@HttpExchange` 인터페이스(`OptimizerHttpApi`, `POST /deployment/solve`)로 선언하고 `RestClient` 위에서 만든다. 연결 제한 시간은 원천 HTTP 모드와 같은 2초, 읽기 제한 시간은 120초다. 4xx, 5xx, 입출력 오류(제한 시간 초과 포함) 모두 다시 시도하지 않는다.
- 요청 본문의 숫자 표기는 위 예시 그대로다. `days`, `capacityCeu`, `roundVoyageDays`는 JSON 정수, `volumeCeu`와 `marginPerCeu`는 문자열이다. `volumeCeu`는 저장 값에서 뒤의 0을 뗀 것(`"9000"`, `"12000.25"`), `marginPerCeu`는 소수 2자리(`"500.00"`)다. 배열의 순서는 문제의 순서(월 순, IMO 번호 순, 항로 코드 순, 수요는 월과 항로 코드 순)다.
- 응답의 형식: 객체이고 `assignments` 배열과 `objective`(소수 문자열)가 있다. 배열의 항목은 객체이고 `period`(`yyyy-MM` 문자열), `vesselImoNumber`, `tradeCode`(문자열), `voyages`(소수 문자열, `^-?\d+(\.\d+)?$`)가 있다. 형식이 아니면 어댑터가 예외를 던진다. 형식만 보고, 업무 규칙(모르는 선박, 요청하지 않은 월, 0 이하의 항차 수, 자리수, INV-D1)은 `deployment`가 저장 전에 검증한다(`docs/02-domain-model.md` 7절). 어댑터를 바꿔도 검증이 빠지지 않게 하려는 것이다.
- 실패 사유(작업의 `errorMessage`): 호출 실패는 `Optimizer call failed after 1 attempt(s): ` 뒤에 상태 코드(`503 Service Unavailable`) 또는 예외 종류(`I/O error (HttpTimeoutException)`). 형식 오류는 `Optimizer response is not in the agreed shape: ` 뒤에 어긋난 위치(`assignments[2].voyages is not a decimal string`). 기준 주소, 응답 본문, 응답의 값, 하위 예외의 메시지는 넣지 않는다. 4xx와 5xx는 어댑터의 상태 처리기가 본문 없는 예외(`503 Service Unavailable on POST /deployment/solve`)로 바꾼다.
