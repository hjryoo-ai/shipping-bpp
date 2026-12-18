# 04. API

요청과 응답의 모양은 `docs/openapi.yaml`이 기준이다. 이 문서는 그 계약을 구현할 때의 규칙과 예시를 담는다. 계약을 바꾸려면 yaml을 먼저 고친다.

## 1. 규칙

- 기준 경로는 `/api/v1`. JSON 필드는 camelCase.
- 소수(금액, 수량, 환율, 지표)는 JSON 문자열이다. `BigDecimal.toPlainString()`으로 쓰고, 지수 표기는 쓰지 않는다.
- 출력 자리수: 금액 2, 수량 2, 비율 지표 4, 차이율 2, 환율 8.
- 월은 `yyyy-MM`, 날짜는 `yyyy-MM-dd`, 시각은 ISO-8601 UTC(`2027-02-02T00:00:00Z`).
- 본문에서 다른 자원을 가리킬 때는 자연 키를 쓴다: `tradeCode`, `accountCode`, `vesselImoNumber`. 경로 변수는 숫자 식별자다.
- 생성은 `201`과 본문, 본문 없는 변경은 `204`, 비동기 작업은 `202`와 `Location: /api/v1/jobs/{jobId}` 헤더, 그리고 작업 본문.
- 목록은 계약에 `page`와 `size`가 있는 것만 페이지로 나눈다.
- 오류는 `application/problem+json`. 코드 목록은 `docs/01-architecture.md`의 오류 응답 표.
- 자연 키가 이미 있는 자원을 만들려 하면(선박 IMO 번호, 항로 코드, 항구 UN/LOCODE, 환율표 코드) `400 validation-failed`이고 `errors`의 `pointer`가 그 필드(`imoNumber`, `code`, `unlocode`)다. 동시에 만들어 DB 유일 조건에 걸려도 같은 응답이다.
- `errors`의 `pointer`는 요청 본문의 루트에서 센다. 본문이 객체면 `lines[2].value`, 배열이면 `[2].rateToUsd`, 배열의 항목 자체면 `[2]`, 본문 전체면 `$`.
- `PUT /fx-rate-sets/{id}/rates`와 `PUT /fuel-prices`는 요청에 담긴 줄만 덮어쓰고 나머지는 둔다. 같은 키(월과 통화, 월과 등급)가 두 번 나오거나, 환율의 통화가 ISO 4217 코드가 아니거나, 저장 자리수(환율 소수 8자리, 연료 단가 소수 2자리)를 넘으면 반올림하지 않고 `400`으로 거부하며 아무것도 저장하지 않는다.
- 응답에 엔터티를 그대로 내보내지 않는다. `internal/web`의 응답 `record`로 변환한다.
- `PUT /vessels/{id}/active`와 `PUT /trades/{id}/active`(M6 이후 추가)는 `active` 하나만 바꾸고 `204`다. 선박이나 항로가 없으면 `404`, `active`가 빠졌거나 `null`이거나 JSON 불리언이 아니면 `400`(`pointer` `active`)이다. `0`, `1`, `"false"` 같은 값을 불리언으로 바꿔 읽지 않는다. 같은 값을 다시 보내도 `204`이고 아무것도 바꾸지 않는다(`updated_at`, `row_version`도 그대로). 값이 바뀌면 `updated_at`이 그 시각이 된다. 같은 선박이나 항로에 대한 요청은 행 잠금으로 차례로 처리한다. 이름, `capacityCeu`, `roundVoyageDays` 같은 다른 속성은 바꾸지 않는다(이미 저장된 배선 계획의 공급 선복과 INV-D1의 일수가 어긋나기 때문이다). `active`의 뜻은 `docs/02-domain-model.md` 2절.
- 본문의 식별자가 없는 자원을 가리키면(`POST /plan-versions`의 `baseVersionId`, `fxRateSetId`) `404`가 아니라 `400 validation-failed`이고 `pointer`는 그 필드다. `404`는 경로가 가리키는 자원이 없을 때만 쓴다.
- 계획 수치(`Line`)의 금액은 원래 통화 그대로 소수 2자리로 낸다. 통화의 기본 소수 자리가 2보다 크면 그 자리수로 낸다. 수량은 소수 2자리다.
- `GET /plan-versions/{id}/lines`의 `tradeCode`가 없는 항로면 빈 배열이다(필터이므로 `400`이 아니다).
- `GET /voyages`는 출항일 최신순, 같으면 `id` 내림차순이다. `departureFrom`과 `departureTo`는 양 끝을 포함한다. `tradeCode`가 없는 항로이거나 `departureFrom`이 `departureTo`보다 늦으면 빈 페이지(`totalItems` 0)다. `page`가 0 미만, `size`가 1~200 밖이면 `400`(`pointer`는 그 파라미터)이다. 마지막 페이지 뒤의 `page`는 `items`가 빈 페이지다.
- `GET /performance/variance`와 `GET /performance/kpis`(M4):
    - `planVersionId`가 없는 버전이면 `400`(`pointer` `planVersionId`). `to`가 `from`보다 앞이거나 `from`부터 `to`까지(양 끝 포함)가 12개월을 넘으면(`2027-01`이면 `2027-12`까지 받고 `2028-01`은 거부한다. 계약의 `ToPeriod`) `400`(`pointer` `to`). 둘 다 어기면 둘 다 담는다. 파라미터가 빠지거나 형식이 틀려도 `400`이고 `pointer`는 그 파라미터다.
    - 계획 버전의 상태는 보지 않는다. `DRAFT` 버전과도 비교할 수 있다.
    - `tradeCode`가 없는 항로면 빈 배열이다(필터이므로 `400`이 아니다). 줄이 없는 월은 결과에 없다.
    - 차이 줄은 월, 항로 코드, 계정 정렬 순서다. 금액(USD)과 수량은 소수 2자리, `variancePct`는 소수 2자리이고 계획이 0이면 `null`이다. `variance`는 저장 자리수의 실적 − 계획을 소수 2자리로 반올림한 값이다.
    - 지표 줄은 월 순, 월 안에서는 계약의 `kpiCode` 열거 순서(`UTILIZATION`, `NET_FREIGHT_PER_CEU`, `OPERATING_RESULT`, `RESULT_PER_DAY`, `TCE_PER_DAY`, `BUNKER_COST_PER_CEU`)다. `tradeCode`를 주면 그 항로의 지표(`tradeCode`가 그 코드), 빼면 전체 지표(`tradeCode`가 `null`)다. 비율 지표는 소수 4자리, 단가·일당 지표와 `OPERATING_RESULT`는 소수 2자리, 정의되지 않으면 `null`이다.
    - 환율 누락(`422 fx-rate-missing`)은 조회한 범위(월과 `tradeCode`)의 줄만 본다. 다른 항로의 환율 누락은 항로를 지정한 조회를 막지 않는다. `errors`는 (월, 통화)마다 하나, 월과 통화 순이고 `pointer` 없이 `message`가 `No FX rate for EUR in 2027-01` 형식이다.
    - 마감된(`CLOSED`) 월을 그 마감의 계획 버전으로 조회하면 스냅샷(`close_variance`, `close_kpi`)에서 읽는다(M5, INV-C7). 범위에 열린 월과 마감된 월이 섞이면 월별로 출처를 나누고, 응답의 모양과 순서는 같다. 다른 계획 버전으로 조회하면 현재 수치로 계산한다. 규칙은 `docs/02-domain-model.md` 8절.
    - 환율 누락은 현재 수치로 계산하는 월의 줄만 본다(스냅샷에는 INV-C5로 환율 누락이 없다).
- `POST /closings/{period}`와 `GET /closings/{period}`(M5): 검사 순서, 응답, 오류의 `errors`는 `docs/02-domain-model.md` 8절과 `docs/05-integration-batch.md` 5절. `period`가 `yyyy-MM`이 아니면 `400`(`pointer` `period`), 본문에 `planVersionId`가 없으면 `400`(`pointer` `planVersionId`)이다.
- `PUT /voyages/{id}/estimate`(M4): 검사 순서와 입력 규칙은 `docs/02-domain-model.md` 6절. 항차가 없으면 `404`, `CANCELLED`면 `400`(`pointer` `voyageId`, INV-V2), 줄 오류의 `pointer`는 `lines[i]`, `lines[i].<필드>`, `bunker`, `bunker.tons`, `bunker.fuelGrade`다.
- 배선(M6): `GET`·`PUT /plan-versions/{id}/deployment`와 `POST /plan-versions/{id}/deployment/optimize`의 검사 순서, `pointer`, 정렬, `CAP_CEU` 재작성, 작업 결과는 `docs/02-domain-model.md` 7절의 "구현 결정 (M6)". `PUT`은 `204`, 최적화는 `202`와 `OPTIMIZE_DEPLOYMENT` 작업이다. `PUT`에서 `voyages`가 `"0"`인 줄은 저장하지 않고 그 월을 비우는 데 쓴다. 최적화의 `periods` 오류 `pointer`는 `periods`(비었거나 12개 초과)와 `periods[i]`다.
- `GET /voyages/{id}/result`(M4): 항차가 없으면 `404`, `planVersionId`가 없는 버전이면 `400`(`pointer` `planVersionId`), 환율이 없으면 `422 fx-rate-missing`(`errors`는 통화마다 하나, `No FX rate for JPY in 2027-01`). 금액은 USD 소수 2자리, `days`는 소수 2자리, `resultPerDay`와 `tcePerDay`는 소수 2자리, `utilization`은 소수 4자리다. 줄이 없는 쪽의 값은 `docs/02-domain-model.md` 6절.

## 2. 구현 규칙

- 컨트롤러는 입력 검증, 서비스 호출, 응답 변환만 한다. 업무 규칙을 넣지 않는다.
- 요청 `record`에 Bean Validation 애너테이션을 붙이고 컨트롤러 파라미터에 `@Valid`를 붙인다. 형식 검증(패턴, 길이, 필수)은 여기서, 업무 규칙(INV-…)은 서비스에서 한다.
- 권한은 메서드에 `@PreAuthorize("hasAuthority('SCOPE_bpp.plan.write')")`처럼 적는다. 계약의 `security`와 같아야 한다. 요청 매핑 메서드마다 반드시 붙인다. 이 애너테이션은 인자 변환과 `@Valid` 검증 **전에** 평가되므로(`docs/01-architecture.md` 7절) scope가 없는 호출자는 형식 오류와 무관하게 `403`을 받는다. 표현식에서 메서드 인자(`#id`)를 쓰지 않는다.
- 컨트롤러 메서드 이름은 계약의 `operationId`와 같게 한다.
- Spring Boot 4는 Jackson 3을 쓴다. 패키지가 `tools.jackson`으로 바뀌었으므로 Jackson 2 예제(`com.fasterxml.jackson.databind`)를 그대로 옮기지 않는다. 소수의 문자열 직렬화는 `platform` 모듈의 전역 설정 한 곳에서 한다.
- 계약 일치 테스트: 각 엔드포인트의 통합 테스트는 응답 본문의 필드 이름과 타입을 계약과 비교한다. 방법은 `docs/06-testing.md`.

## 3. 엔드포인트

| 메서드와 경로 | 필요한 scope | 모듈 | 마일스톤 |
| --- | --- | --- | --- |
| `GET /vessels`, `GET /trades`, `GET /accounts`, `GET /fx-rate-sets`, `GET /fx-rate-sets/{id}/rates`, `GET /fuel-prices` | `bpp.read` | masterdata | M1 |
| `POST /vessels`, `POST /trades`, `POST /fx-rate-sets`, `PUT /fx-rate-sets/{id}/rates`, `PUT /fuel-prices` | `bpp.masterdata.write` | masterdata | M1 |
| `GET /jobs/{jobId}` | `bpp.read` | platform | M1 |
| `GET /plan-versions`, `GET /plan-versions/{id}`, `GET /plan-versions/{id}/lines` | `bpp.read` | planning | M2 |
| `POST /plan-versions`, `DELETE /plan-versions/{id}`, `PUT /plan-versions/{id}/lines` | `bpp.plan.write` | planning | M2 |
| `POST /plan-versions/{id}/confirm` | `bpp.plan.confirm` | planning | M2 |
| `GET /integration/loads`, `GET /integration/loads/{id}` | `bpp.read` | integration | M3 |
| `POST /integration/loads` | `bpp.integration` | integration | M3 |
| `GET /voyages`, `GET /voyages/{id}` | `bpp.read` | voyage | M3 |
| `GET /ports` | `bpp.read` | masterdata | M3 이후 추가 |
| `POST /ports` | `bpp.masterdata.write` | masterdata | M3 이후 추가 |
| `PUT /vessels/{id}/active`, `PUT /trades/{id}/active` | `bpp.masterdata.write` | masterdata | M6 이후 추가 |
| `GET /performance/variance`, `GET /performance/kpis` | `bpp.read` | performance | M4 |
| `PUT /voyages/{id}/estimate` | `bpp.plan.write` | voyage | M4 |
| `GET /voyages/{id}/result` | `bpp.read` | performance | M4 |
| `GET /closings/{period}` | `bpp.read` | performance | M5 |
| `POST /closings/{period}` | `bpp.close` | performance | M5 |
| `GET /plan-versions/{id}/deployment` | `bpp.read` | deployment | M6 |
| `PUT /plan-versions/{id}/deployment`, `POST /plan-versions/{id}/deployment/optimize` | `bpp.plan.write` | deployment | M6 |

## 4. 예시

### 버전을 만들고 수치를 넣고 확정한다

```http
POST /api/v1/plan-versions
Content-Type: application/json

{ "code": "FY2027-BUDGET-V1", "type": "BUDGET", "fiscalYear": 2027, "fxRateSetId": 1 }
```

```http
PUT /api/v1/plan-versions/1/lines
Content-Type: application/json

{
  "lines": [
    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "12000" },
    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "CAP_CEU", "value": "15000" },
    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "REV_FREIGHT", "value": "9600000", "currency": "USD" },
    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": "400000", "currency": "EUR" }
  ]
}
```

```http
POST /api/v1/plan-versions/1/confirm
```

확정 조건을 어긴 경우의 응답. `pointer`는 조건 1(수치 없음)이면 `lines`, 조건 2는 환율이 없는 줄, 조건 3은 `CAP_CEU`가 없는 (월, 항로)의 `VOL_CEU` 줄이다. 조건 순서대로, 조건 안에서는 월·항로 코드·계정 정렬 순서대로 담는다.

```json
{
  "type": "urn:bpp:problem:plan-version-not-confirmable",
  "title": "Plan version cannot be confirmed",
  "status": 422,
  "code": "plan-version-not-confirmable",
  "errors": [
    { "pointer": "lines[2027-01/KR-EU/COST_PORT]", "message": "No FX rate for EUR in 2027-01" }
  ]
}
```

### 확정된 버전을 바꾸려 한다

```json
{
  "type": "urn:bpp:problem:plan-version-not-draft",
  "title": "Plan version is not a draft",
  "status": 409,
  "code": "plan-version-not-draft",
  "detail": "Plan version FY2027-BUDGET-V1 is CONFIRMED. Copy it to a new version to make changes."
}
```

### 차이 조회

골든 데이터의 값이다.

```http
GET /api/v1/performance/variance?planVersionId=1&from=2027-01&to=2027-01&tradeCode=KR-EU
```

```json
[
  { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU",
    "planValue": "12000.00", "actualValue": "11400.00", "variance": "-600.00", "variancePct": "-5.00" },
  { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT",
    "planValue": "440000.00", "actualValue": "451000.00", "variance": "11000.00", "variancePct": "2.50" }
]
```

### 지표 조회

```http
GET /api/v1/performance/kpis?planVersionId=1&from=2027-01&to=2027-01
```

```json
[
  { "period": "2027-01", "tradeCode": null, "kpiCode": "UTILIZATION", "planValue": "0.8000", "actualValue": "0.7920" },
  { "period": "2027-01", "tradeCode": null, "kpiCode": "TCE_PER_DAY", "planValue": "54619.05", "actualValue": "52627.36" }
]
```

### 월 마감

```http
POST /api/v1/closings/2027-01
Content-Type: application/json

{ "planVersionId": 1 }
```

```http
HTTP/1.1 202 Accepted
Location: /api/v1/jobs/5b0c1c1e-8a3e-4c57-9d53-2f1f7a6f0b11

{ "id": "5b0c1c1e-8a3e-4c57-9d53-2f1f7a6f0b11", "type": "MONTH_END_CLOSE", "status": "QUEUED", "createdAt": "2027-02-03T01:00:00Z" }
```
