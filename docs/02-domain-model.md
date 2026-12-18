# 02. 도메인 모델

계획과 실적을 "월 × 항로 × 계정"이라는 같은 모양의 줄로 다룬다. 차이 분석은 두 줄 집합의 대조이고, 지표는 계정별 합계에서 계산한다.

불변 규칙에는 번호(`INV-…`)가 있다. 규칙마다 최소 하나의 테스트가 있어야 하며, 테스트 이름이나 `@DisplayName`에 규칙 번호를 적는다.

## 1. 값 타입 (`shared`)

| 타입 | 정의 | 규칙 |
| --- | --- | --- |
| `Money` | `record Money(BigDecimal amount, Currency currency)` | 생성 시 통화의 기본 소수 자리(`Currency.getDefaultFractionDigits()`)로 `HALF_UP` 정규화. 통화가 다른 값끼리 더하거나 빼면 예외 |
| `Period` | `record Period(YearMonth value)` | API 표기는 `yyyy-MM`. DB에는 그 달 1일(`date`)로 저장 |
| `LineValue` | `sealed interface LineValue permits Quantity, Amount` | 계정 단위가 `MONEY`면 `Amount(Money)`, `CEU`나 `DAY`면 `Quantity(BigDecimal)` |

```java
public sealed interface LineValue permits Quantity, Amount {
    BigDecimal number();
}
public record Quantity(BigDecimal number) implements LineValue {}
public record Amount(Money money) implements LineValue {
    public BigDecimal number() { return money.amount(); }
}

static String currencyOf(LineValue value) {
    return switch (value) {
        case Quantity _ -> null;
        case Amount(Money money) -> money.currency().getCurrencyCode();
    };
}
```

### 반올림

| 값 | 규칙 |
| --- | --- |
| 금액 | 통화의 기본 소수 자리, `HALF_UP` |
| USD 환산 | **줄 하나씩** `금액 × rate_to_usd`를 소수 2자리 `HALF_UP`으로 만든 뒤 합산. USD 줄은 환산하지 않음 |
| 수량(CEU, 일수) | 저장은 소수 4자리까지, API 출력은 소수 2자리 |
| 비율 지표 | 소수 4자리 `HALF_UP` |
| 단가·일당 지표 | 소수 2자리 `HALF_UP` |
| 차이율(%) | `(실적 − 계획) ÷ |계획| × 100`, 소수 2자리 `HALF_UP`. 계획이 0이면 `null` |

합산 뒤 환산하면 결과가 달라진다. 1,000,007 KRW 세 줄을 환율 0.0007로 환산하면 줄 단위로는 2,100.00, 합산 뒤 환산으로는 2,100.01이다. 정답은 2,100.00이다.

`float`와 `double`은 금액, 수량, 환율 어디에도 쓰지 않는다. PostgreSQL의 `round(numeric, int)`와 Java의 `HALF_UP`은 음수에서도 같은 결과를 낸다(−2.625 → −2.63).

## 2. 기준정보 (`masterdata`)

| 엔터티 | 식별 | 주요 속성 | 규칙 |
| --- | --- | --- | --- |
| `Vessel` | IMO 번호(숫자 7자리) | 선명, `capacityCeu`, `ownership`(`OWNED`, `CHARTERED`), `active` | `capacityCeu > 0` |
| `Trade` | 코드(`^[A-Z0-9-]{2,20}$`) | 이름, 출발·도착 권역, `roundVoyageDays`, `active` | `roundVoyageDays`는 배선 계산에 필요. 없으면 그 항로는 배선 대상에서 제외 |
| `Port` | UN/LOCODE(`^[A-Z]{2}[A-Z0-9]{3}$`) | 이름 | `POST /ports`로 등록한다. 항차 적재는 항구를 만들지 않는다 |

선박과 항로의 `active`:

- 만들 때는 활성이다. `PUT /vessels/{id}/active`와 `PUT /trades/{id}/active`(M6 이후 추가)로 바꾼다. API로 바꿀 수 있는 속성은 `active` 하나다. 이름, `capacityCeu`, `roundVoyageDays`를 바꾸면 이미 저장된 배선 계획(`capacityCeu = voyages × vessel.capacityCeu`, INV-D1의 일수)과 어긋나므로 수정 API를 두지 않는다.
- 비활성인 선박과 항로는 배선의 **새 배정**과 **최적화 입력**에서 빠진다(7절 "배선 대상"). 그 밖의 것은 그대로다. 이미 저장된 배정과 그 복사본(INV-P8), 계획 수치(`CAP_CEU` 포함), 항차와 항차 적재, 실적과 실적 반영, 차이와 지표 조회는 `active`를 보지 않는다.
- 다시 활성으로 바꾸면 곧바로 새로 배정할 수 있다. 같은 값을 다시 보내면 아무것도 바꾸지 않는다.
| `Account` | 코드 | 유형, 단위, 비용 분류, 정렬 순서 | 아래 10개가 고정. API로 바꾸지 않음 |
| `FxRateSet` | 코드 | 설명, `locked`, 월별·통화별 `rateToUsd` | **INV-M1** `locked`인 환율표는 바꿀 수 없다 |
| `FuelPrice` | (월, 연료 등급) | `priceUsdPerTon` | 등급은 `HFO`, `VLSFO`, `MGO`, `LNG` |

### 계정

| 코드 | 유형 | 단위 | 비용 분류 | 뜻 |
| --- | --- | --- | --- | --- |
| `VOL_CEU` | `VOLUME` | `CEU` | | 선적 물동량 |
| `CAP_CEU` | `CAPACITY` | `CEU` | | 공급 선복 |
| `DAYS_VOYAGE` | `DAYS` | `DAY` | | 항차 일수 |
| `REV_FREIGHT` | `REVENUE` | `MONEY` | | 운임 수입 |
| `REV_OTHER` | `REVENUE` | `MONEY` | | 기타 수입 |
| `COST_BUNKER` | `COST` | `MONEY` | `VOYAGE` | 연료비 |
| `COST_PORT` | `COST` | `MONEY` | `VOYAGE` | 항비 |
| `COST_CANAL` | `COST` | `MONEY` | `VOYAGE` | 운하 통과료 |
| `COST_CARGO` | `COST` | `MONEY` | `VOYAGE` | 하역비 |
| `COST_CHARTER` | `COST` | `MONEY` | `VESSEL` | 용선료 |

## 3. 계획 (`planning`)

### 계획 버전

| 속성 | 설명 |
| --- | --- |
| `code` | 유일. `^[A-Z0-9-]{3,40}$`. 예: `FY2027-BUDGET-V1` |
| `type` | `BUDGET` 또는 `FORECAST` |
| `fiscalYear` | 회계연도. 역년과 같다 |
| `status` | `DRAFT` 또는 `CONFIRMED` |
| `baseVersionId` | 복사해서 만든 경우 원본 |
| `fxRateSetId` | 이 버전에 고정된 환율표 |
| `createdBy`, `createdAt`, `confirmedBy`, `confirmedAt` | 감사 정보 |

```mermaid
stateDiagram-v2
    [*] --> DRAFT: 생성 또는 복사
    DRAFT --> DRAFT: 수치 입력
    DRAFT --> CONFIRMED: 확정
    DRAFT --> [*]: 삭제
    note right of CONFIRMED
        종착 상태. 수정과 삭제 불가.
        고치려면 복사해서 새 버전을 만든다.
    end note
```

### 계획 수치

한 줄은 (버전, 월, 항로, 계정)에 값 하나다.

### 규칙

- **INV-P1** `CONFIRMED` 버전과 그 수치는 수정하거나 삭제할 수 없다. 애플리케이션이 먼저 막고(`409 plan-version-not-draft`), DB 트리거가 한 번 더 막는다.
- **INV-P2** 수치의 월은 버전의 회계연도 안에 있어야 한다.
- **INV-P3** (버전, 월, 항로, 계정)은 유일하다.
- **INV-P4** 계정 단위가 `MONEY`면 통화가 필수이고, 아니면 통화가 없어야 한다.
- **INV-P5** 계획 값은 0 이상이다.
- **INV-P6** 확정 조건. 하나라도 어기면 `422 plan-version-not-confirmable`이고 `errors`에 어긴 조건을 모두 담는다.
    1. 수치가 한 줄 이상 있다.
    2. USD가 아닌 모든 수치에 대해 환율표에 그 월과 통화의 환율이 있다.
    3. `VOL_CEU`가 있는 (월, 항로)에는 `CAP_CEU`도 있다.
- **INV-P7** 확정하면 그 버전의 환율표를 `locked`로 바꾼다. 확정과 같은 트랜잭션이다.
- **INV-P8** 복사는 원본의 상태와 무관하게 가능하다. 새 버전은 `DRAFT`이고 원본의 모든 수치와 배선 계획을 가진다. 환율표는 요청에서 지정하지 않으면 원본과 같다.
    - 복사본의 `fiscalYear`는 원본과 같아야 한다. 다르면 `400 validation-failed`(`pointer` `fiscalYear`)다. 원본 수치의 월을 옮기거나 버리지 않는다(INV-P2와 "모든 수치"를 함께 지키기 위해).
    - 배선 계획의 복사(M6): `planning`은 `deployment`에 의존할 수 없고 애플리케이션 이벤트도 쓰지 않는다(`docs/01-architecture.md` 3절). 그래서 `planning`이 포트 `planning.PlanVersionCopyParticipant`를 공개하고 `deployment`가 구현한다. `planning`은 수치를 복사한 뒤 **같은 트랜잭션에서** 등록된 구현을 모두 부른다. 하나라도 실패하면 버전 생성 전체가 되돌려진다. 배선 계획은 줄마다 그대로(항차 수, 공급 선복, 출처) 복사하고 `updated_by`와 `updated_at`만 복사한 사람과 시각이다. `CAP_CEU`는 수치이므로 수치 복사에 이미 들어 있다. 복사한 배정의 선박이나 항로가 그 사이 비활성이 됐어도 그대로 복사한다.
- 다른 버전의 `baseVersionId`로 쓰이는 `DRAFT` 버전은 삭제하지 않고 `400 validation-failed`(`pointer` `planVersionId`)로 거부한다. `plan_version.base_version_id` 외래 키에 삭제 규칙이 없고, 복사본이 확정돼 있으면 그 값을 지울 수도 없기 때문이다. 복사본을 먼저 지워야 한다.
- **동시 실행.** 수치 입력, 확정, 삭제, 배선 변경(`lockDraft`)은 버전 행을 `select ... for update`(Hibernate는 PostgreSQL에서 `for no key update`)로 잠그고 시작한다. 그래서 같은 버전에서는 차례로만 일어난다. 확정이 먼저 잠그면 기다리던 수치 입력은 확정된 버전을 보고 `409 plan-version-not-draft`이고, 수치 입력이 먼저 잠그면 기다리던 확정은 그 입력이 커밋된 뒤의 수치로 INV-P6을 판정한다.
    - 복사는 원본 행을 `select ... for share`로 읽는다(2026-12-18 추가). 이 잠금은 위의 잠금과만 충돌하므로 같은 원본의 복사끼리는 막지 않는다. 삭제가 먼저 잠그면 복사는 기다렸다가 원본이 없어 `400`(`pointer` `baseVersionId`, "does not exist")이고, 복사가 먼저 잠그면 삭제는 기다렸다가 커밋된 복사본을 보고 위의 `400`(`pointer` `planVersionId`)이다. 이 잠금이 없을 때는 두 순서 모두 외래 키 위반으로 `500`이었다. 외래 키 검사가 원본 행에 거는 `for key share`는 삭제 쪽의 `for no key update`와 충돌하지 않아서, 삭제가 복사본을 보지 못한 채 원본을 지우거나 복사가 지워진 원본을 가리키게 되기 때문이다. 확인: `planning.PlanVersionConcurrencyTests`.

### 수치 일괄 입력

`PUT /plan-versions/{id}/lines`는 요청에 담긴 줄만 덮어쓴다(upsert). `value`가 `null`인 줄은 삭제한다. 한 줄이라도 규칙을 어기면 아무것도 저장하지 않고 `400 validation-failed`로 줄별 사유를 돌려준다. 한 번에 최대 `bpp.plan.max-lines-per-request`줄이다.

- 검사 순서: 버전이 없으면 `404`, 확정됐으면 `409`(INV-P1), 그다음 줄 검사(`400`). 최대 줄 수를 넘으면 줄을 보지 않고 `lines` 하나로 거부한다.
- `value`는 반드시 있어야 한다. 빠지면 `400`(`lines[i].value`, "is required")이다. 빠진 필드를 삭제로 읽지 않는다. 삭제 줄(`value: null`)은 통화 규칙(INV-P4)을 보지 않는다.
- 수량이 저장 자리수(소수 4자리, 정수 15자리)를 넘으면 반올림하지 않고 `400`이다(M1의 환율·연료 단가와 같다). 금액은 `Money`가 통화의 소수 자리로 `HALF_UP` 정규화한 뒤 저장한다(1절). 정규화 전 값이 음수면 INV-P5 위반이다.
- 통화는 ISO 4217 코드이면서 기본 소수 자리가 있어야 한다(`XXX` 같은 코드는 받지 않는다).

## 4. 실적 (`performance`)

실적 한 줄은 (월, 항로, 계정)에 값 하나이고, 선택적으로 항차에 연결된다. 원천의 식별자 (`sourceSystem`, `sourceKey`)로 유일하다. 같은 (월, 항로, 계정)에 여러 줄이 있을 수 있으며 조회할 때 합산한다.

- **INV-A1** 적재는 멱등이다. (`sourceSystem`, `sourceKey`)가 같은 줄이 이미 있으면 `sourceUpdatedAt`이 더 최신일 때만 덮어쓴다. 같거나 오래된 것은 건너뛴다(`SKIPPED`). 기준 SQL은 `docs/sql/actual-upsert.sql`.
- **INV-A2** 마감 중이거나 마감된 월의 실적은 받지 않는다(`REJECTED`, 사유 `PERIOD_CLOSED`).
- **INV-A3** 모르는 항로, 계정, 항차를 가리키면 받지 않는다(`REJECTED`, 사유 `UNKNOWN_REFERENCE`).
- **INV-A4** 통화 규칙은 INV-P4와 같다(`REJECTED`, 사유 `INVALID_CURRENCY`).
- **INV-A5** 실적 값은 음수일 수 있다(정정, 환입).
- **INV-A6** 원천이 삭제를 알리면(`deleted: true`) 그 줄을 지운다. INV-A1과 INV-A2가 똑같이 적용된다.
    - INV-A2는 들어온 레코드의 월과, 같은 원천 키로 이미 저장된 줄의 월을 모두 본다. 마감 중이거나 마감된 월의 줄은 덮어쓰기, 삭제, 다른 월로 옮기는 수정 어느 것으로도 바뀌지 않는다.
    - 삭제 알림이 저장된 줄보다 최신일 때만 지운다(`APPLIED`, `inserted = false`). 같거나 오래되면 `SKIPPED`. 지울 줄이 없으면 `SKIPPED`다(삭제 알림은 기록하지 않는다).
    - 검사 순서, 금액과 수량의 자리수, 반환값의 전체 표는 `docs/05-integration-batch.md` 4절의 "반영 API".

적재 결과는 닫힌 타입으로 표현한다. 항차와 환율 적재도 같은 타입을 쓰므로 `shared` 모듈에 둔다.

```java
public sealed interface IngestOutcome permits Applied, Skipped, Rejected {}
public record Applied(boolean inserted) implements IngestOutcome {}
public record Skipped() implements IngestOutcome {}
public record Rejected(RejectReason reason, String detail) implements IngestOutcome {}

public enum RejectReason { PERIOD_CLOSED, UNKNOWN_REFERENCE, INVALID_CURRENCY, INVALID_PAYLOAD }
```

## 5. 차이와 지표 (`performance`)

### 차이

기준 SQL은 `docs/sql/variance.sql`이다. 결과의 한 줄은 (월, 항로, 계정)의 계획 값, 실적 값, 차이, 차이율이다.

- `MONEY` 계정은 USD로 환산한 값이다. 환율표는 비교 대상 계획 버전에 고정된 것을 계획과 실적 양쪽에 똑같이 쓴다.
- 한쪽에만 있는 줄은 없는 쪽을 0으로 본다.
- 환율이 없는 줄이 하나라도 있으면 수치를 돌려주지 않고 `422 fx-rate-missing`으로 응답한다.

### 지표

지표는 계정별 합계에서 계산한다. 비율의 평균을 내지 않는다. 계획과 실적에 같은 함수(`KpiCalculator`)를 쓴다.

| 코드 | 정의 | 자리수 |
| --- | --- | --- |
| `UTILIZATION` | `VOL_CEU ÷ CAP_CEU` | 4 |
| `NET_FREIGHT_PER_CEU` | `REV_FREIGHT ÷ VOL_CEU` | 2 |
| `OPERATING_RESULT` | 수입 계정 합 − 비용 계정 합 | 2 |
| `RESULT_PER_DAY` | `OPERATING_RESULT ÷ DAYS_VOYAGE` | 2 |
| `TCE_PER_DAY` | (수입 계정 합 − 비용 분류가 `VOYAGE`인 계정 합) ÷ `DAYS_VOYAGE` | 2 |
| `BUNKER_COST_PER_CEU` | `COST_BUNKER ÷ VOL_CEU` | 2 |

- **INV-K1** 분모가 0이거나 없으면 지표 값은 `null`이다. 예외를 던지지 않는다.
- **INV-K2** 범위(항로 하나 또는 전체)의 지표는 그 범위의 계정 합계로 계산한다.

검증된 예시 값은 `docs/06-testing.md`의 골든 데이터에 있다.

구현 결정(M4):

- 지표는 차이 조회의 줄(월, 항로, 계정)에서 계산한다. 계획 쪽은 `planValue`, 실적 쪽은 `actualValue`를 계정 합계로 쓴다. 그래서 한쪽에만 있는 계정은 다른 쪽에서 0이다.
- 범위에 줄이 없는 계정은 0으로 본다. 분자가 0이면 지표는 0이고, 분모가 0이면 `null`이다(INV-K1). 예: `VOL_CEU`는 있고 `REV_FREIGHT`가 없으면 `NET_FREIGHT_PER_CEU`는 `0.00`. 계정이 하나도 없으면 비율 지표는 모두 `null`이고 `OPERATING_RESULT`는 `0.00`이다.
- 수입 계정 합은 유형이 `REVENUE`인 계정(`REV_FREIGHT`, `REV_OTHER`)의 합, 비용 계정 합은 유형이 `COST`인 계정의 합이다. `NET_FREIGHT_PER_CEU`의 분자는 `REV_FREIGHT`만이다.
- 나눗셈은 반올림 전의 값으로 한 번만 하고 지표의 자리수로 `HALF_UP` 반올림한다(`RESULT_PER_DAY`는 반올림하지 않은 영업 결과 ÷ 일수).
- 월과 범위에 차이 줄이 하나도 없으면 그 월의 지표 줄은 없다(6개를 `null`로 채우지 않는다).

## 6. 항차와 채산 (`voyage`, `performance`)

`voyage` 모듈이 항차와 예상 채산을, `performance` 모듈이 실적 채산과 결과 비교를 맡는다.

| 속성 | 설명 |
| --- | --- |
| `voyageNo` | 유일 |
| `vessel`, `trade` | 필수 |
| `departureDate`, `arrivalDate` | `arrivalDate >= departureDate` |
| `status` | `PLANNED`, `SAILING`, `COMPLETED`, `CANCELLED` |
| `sourceSystem`, `sourceKey`, `sourceUpdatedAt` | 원천 식별. 실적과 같은 멱등 규칙 |
| `loadPort`, `dischargePort` | 선택. UN/LOCODE로 가리키는 항구 |

항차는 원천(`VOYAGES` 피드)에서만 들어온다. `voyageNo`가 다른 원천 키의 항차와 겹치면 거부하고, 실적이 연결된 항차는 지우지 않으며, 모르는 항구는 만들지 않고 거부한다. 전체 규칙은 `docs/05-integration-batch.md` 4절의 "반영 API".

### 예상 채산 입력

계정별 값을 받는다. 연료비는 금액 또는 소모량으로 받을 수 있다.

```java
public sealed interface BunkerInput permits BunkerAmount, BunkerConsumption {}
public record BunkerAmount(Money amount) implements BunkerInput {}
public record BunkerConsumption(BigDecimal tons, FuelGrade grade) implements BunkerInput {}
```

- **INV-V1** `BunkerConsumption`은 `tons × 출항 월의 연료 단가`로 `COST_BUNKER`(USD)를 계산해 저장한다. 그 월과 등급의 단가가 없으면 `400 validation-failed`.
- **INV-V2** `CANCELLED` 항차에는 예상 채산을 입력할 수 없다. 응답은 `400 validation-failed`이고 `pointer`는 경로 변수 `voyageId`다(M4에서 정함). 8절 오류 코드 표 안에서 고른 것이며, 다른 버전의 원본인 계획 버전의 삭제 거부(`pointer` `planVersionId`)와 같은 방식이다.

입력 규칙(M4에서 정함):

- 요청은 항차의 예상 채산 전체를 바꾼다. 요청에 없는 계정의 값은 지운다. `lines`가 비고 `bunker`가 없으면 예상 채산이 모두 지워진다.
- 검사 순서: 항차가 없으면 `404`, `CANCELLED`면 `400`(`voyageId`, INV-V2), 그다음 줄과 `bunker` 검사(`400`, 사유를 모두 담는다). 하나라도 어기면 아무것도 바꾸지 않는다.
- 줄의 규칙은 계획 수치와 같다. 계정은 10개 중 하나이고 한 번만 나온다. 통화는 INV-P4. 값은 0 이상(INV-P5와 같다. 예상은 정정이 아니므로 음수를 받지 않는다). 수량은 소수 4자리·정수 15자리까지이고 넘으면 반올림하지 않고 거부한다. 금액은 `Money`가 통화의 소수 자리로 `HALF_UP` 정규화한 뒤 저장한다.
- `COST_BUNKER`는 줄(`BunkerAmount`, 받은 통화 그대로 저장) 또는 `bunker`(`BunkerConsumption`) 하나로만 받는다. 둘 다 있으면 `pointer` `bunker`로 거부한다.
- `bunker.tons`는 0 이상, 소수 4자리·정수 15자리까지. 단가는 출항일이 속한 월의 것이다. 단가가 없으면 `pointer` `bunker.fuelGrade`다. 계산한 금액은 USD 소수 2자리 `HALF_UP`이다.

### 채산 결과

| 항목 | 정의 |
| --- | --- |
| `revenue` | 수입 계정 합(USD) |
| `voyageCost` | 비용 분류 `VOYAGE` 합(USD) |
| `vesselCost` | 비용 분류 `VESSEL` 합(USD) |
| `result` | `revenue − voyageCost − vesselCost` |
| `days` | `DAYS_VOYAGE` 줄이 있으면 그 값, 없으면 `arrivalDate − departureDate`(일) |
| `resultPerDay` | `result ÷ days` |
| `tcePerDay` | `(revenue − voyageCost) ÷ days` |
| `utilization` | `VOL_CEU ÷ vessel.capacityCeu` |

- 예상(`ESTIMATE`)은 `voyage_estimate_line`에서, 실적(`ACTUAL`)은 그 항차에 연결된 `actual_line`에서 계산한다.
- 환산은 요청의 계획 버전에 고정된 환율표와 출항 월의 환율을 쓴다.
- 0으로 나누는 항목은 `null`이다(INV-K1).

구현 결정(M4):

- 실적 줄은 월과 무관하게 그 항차에 연결된 것을 모두 더하고, 모두 출항 월의 환율로 환산한다(줄마다 소수 2자리로 만든 뒤 합산). 환산할 줄 가운데 환율이 없는 통화가 있으면 `422 fx-rate-missing`이고 `errors`에 통화와 출항 월을 담는다(예상과 실적 양쪽을 모아 통화 순).
- 줄이 없는 계정은 0이다. 예상이나 실적 줄이 하나도 없는 쪽은 금액이 모두 `0.00`, `days`는 날짜로 계산한 일수, `resultPerDay`와 `tcePerDay`는 `0.00`(일수가 0이면 `null`), `utilization`은 `0.0000`이다.
- `days`는 `DAYS_VOYAGE` 줄이 있으면 그 합(실적은 여러 줄일 수 있다), 없으면 `arrivalDate − departureDate`의 일수다. API 출력은 수량과 같이 소수 2자리다. 일당 값은 반올림 전의 `days`로 나눈다.
- `utilization`의 분모는 선박의 `capacityCeu`다. `CAP_CEU` 줄은 쓰지 않는다.
- 취소된 항차도 결과를 조회할 수 있다.

검증된 예시: 수입 3,000,000, 연료 900톤 × 600 = 540,000, 항비 80,000, 운하 250,000, 용선료 1,200,000, 30일이면 `result` 930,000, `resultPerDay` 31,000.00, `tcePerDay` 71,000.00이다.

## 7. 배선 (`deployment`)

배선 계획의 한 줄은 (버전, 월, 선박, 항로)에 항차 수(`voyages`, 소수 2자리)와 공급 선복(`capacityCeu = voyages × vessel.capacityCeu`)이다.

- **INV-D1** 한 선박의 한 달 사용 일수 `Σ voyages × trade.roundVoyageDays`는 그 달의 일수를 넘지 못한다.
- **INV-D2** `DRAFT` 버전의 배선 계획만 바꿀 수 있다. 애플리케이션이 먼저 막고(`409 plan-version-not-draft`), DB 트리거(`trg_deployment_assignment_guard`, V4)가 한 번 더 막는다.
- **INV-D3** 배선 계획을 저장하면 영향받은 (월, 항로)의 `CAP_CEU` 계획 수치를 `Σ capacityCeu`로 다시 쓴다. `planning`의 공개 API를 호출하며 같은 트랜잭션이다.

### 최적화 포트

```java
public interface DeploymentOptimizer {
    DeploymentSolution optimize(DeploymentProblem problem);
}
```

| 문제 입력 | 출처 |
| --- | --- |
| 월 목록 | 요청 |
| 선박: 식별자, `capacityCeu`, 월별 가용 일수(그 달의 일수) | `masterdata` |
| 항로: 식별자, `roundVoyageDays` | `masterdata` |
| 수요(월, 항로) | 계획 수치 `VOL_CEU` |
| CEU당 공헌이익(월, 항로) | `(REV_FREIGHT − 비용 분류 VOYAGE 합) ÷ VOL_CEU`, USD. 수요가 0이면 0 |

- 결정 변수는 (월, 선박, 항로)별 항차 수다. 목적은 `Σ 공헌이익 × min(수요, 공급 선복)`의 최대화이고, 제약은 INV-D1이다.
- 구현은 두 개다. `GreedyDeploymentOptimizer`(`deployment` 모듈, 기본값)와 `HttpDeploymentOptimizer`(`integration` 모듈, 외부 최적화 서비스 호출).

### 기준 휴리스틱 (`GreedyDeploymentOptimizer`)

최적해를 보장하지 않는 결정적 기준선이다. 외부 솔버가 없을 때의 기본 동작이자 테스트 기준이다.

1. 월마다 따로 계산한다.
2. CEU당 공헌이익이 **음수인 항로는 빼고**, 남은 항로를 공헌이익이 큰 순으로 정렬한다. 같으면 항로 코드 오름차순. 공헌이익이 0인 항로는 남긴다.
3. 각 항로에 대해 선박을 `capacityCeu`가 큰 순으로 훑는다. 같으면 IMO 번호 오름차순.
4. 그 선박의 항차 수는 `min(남은 일수 ÷ roundVoyageDays, 남은 수요 ÷ capacityCeu)`를 소수 2자리로 **내림**한 값이다. 0이면 건너뛴다.
5. 선박의 남은 일수와 항로의 남은 수요를 줄인다. 수요가 0이 되면 다음 항로로 간다.

2단계의 제외는 목적 함수 때문이다. 음수 항로에 선복을 주면 `Σ 공헌이익 × min(수요, 공급 선복)`이 줄어든다. 음수 항로는 정렬에서 늘 맨 뒤이므로 빼도 다른 항로의 배정은 같고, 음수 항로에 갔을 선박의 일수는 쓰지 않고 남는다. 0인 항로는 목적 함수를 낮추지 않으므로 지금처럼 배정한다. 이 제외는 기준 휴리스틱의 규칙이다. 다른 구현(HTTP 최적화)이 음수 항로에 배정한 해는 아래 "해 검증"의 규칙대로 받는다.

검증된 예시는 `docs/06-testing.md`에 있다.

### 구현 결정 (M6)

**배정 한 줄.** (버전, 월, 선박, 항로)는 유일하다. `voyages`는 0보다 크고 소수 2자리, 정수 4자리까지다(`numeric(6,2)`). 자리수를 넘으면 반올림하지 않고 거부한다. `capacityCeu = voyages × vessel.capacityCeu`이고 반올림이 없다(소수 2자리 × 정수). 출처는 `PUT`이 `MANUAL`, 최적화가 `OPTIMIZER`다.

**배선 대상.** 활성 선박과, 활성이면서 `roundVoyageDays`가 있는 항로만 새로 배정할 수 있다. `PUT`은 그 밖의 선박과 항로를 `400`으로 거부하고, 최적화 문제에는 처음부터 넣지 않는다. 이미 저장된 배정은 선박이나 항로가 나중에 비활성이 돼도 그대로 둔다. 활성 여부는 `PUT /vessels/{id}/active`와 `PUT /trades/{id}/active`로 바꾼다(M6 이후 추가, 2절). 판정은 배선을 저장하거나 문제를 만드는 시점의 값이다.

**`PUT /plan-versions/{id}/deployment`.**

- 검사 순서: 버전이 없으면 `404`, `CONFIRMED`면 `409 plan-version-not-draft`(INV-D2), 그다음 줄 검사(`400`, 사유를 모두 담는다). 하나라도 어기면 아무것도 바꾸지 않는다.
- 요청에 나온 월의 배정을 **모두** 지우고 요청의 줄로 바꾼다. 요청에 없는 월은 그대로다.
- `voyages`가 `0`인 줄은 저장하지 않는다. 그 월이 요청에 나왔다는 표시만 한다. 그래서 `{"period": "2027-04", …, "voyages": "0"}` 한 줄로 그 월의 배정을 모두 지울 수 있다(계약에 삭제 요청이 따로 없다). 음수는 거부한다.
- 줄 검사와 `pointer`: 월이 버전의 회계연도 밖(`assignments[i].period`, INV-P2. 배정의 월이 곧 `CAP_CEU` 수치의 월이다), 모르는 선박·비활성 선박(`assignments[i].vesselImoNumber`), 모르는 항로·비활성 항로·`roundVoyageDays`가 없는 항로(`assignments[i].tradeCode`), 항차 수의 범위와 자리수(`assignments[i].voyages`), 같은 (월, 선박, 항로)가 다시 나옴(뒤에 나온 줄의 `assignments[i]`). 모르는 값은 메시지에 되풀이하지 않는다.
- INV-D1: (월, 선박)마다 `Σ voyages × roundVoyageDays`가 그 달의 일수를 넘으면 그 (월, 선박)의 줄마다 `assignments[i].voyages`에 `INV-D1: vessel 9000012 would sail 36.00 days in 2027-04, which has 30 days`를 담는다. 요청에 나온 월은 통째로 바뀌므로 요청의 줄만 보면 된다.

**INV-D2와 확정의 경합.** 배선을 바꾸는 트랜잭션은 맨 앞에서 `planning`의 공개 API `PlanVersions.lockDraft`로 버전 행을 잠근다(`select ... for update`, 확정·삭제·수치 입력과 같은 잠금). 그래서 확정과 배선 저장은 차례로만 일어나고, 확정된 버전의 배선은 바뀌지 않는다. 이 잠금과 상태 검사가 1차 방어선이다. 2차 방어선은 `deployment_assignment`의 트리거 `trg_deployment_assignment_guard`(V4)다. `plan_line_guard`와 같은 방식으로, 확정된 버전의 배정에 대한 삽입·수정·삭제를 SQLSTATE `23514`로 거부한다. 수정은 바꾸기 전과 뒤의 버전을 모두 본다. `DRAFT` 버전의 배선 저장과 최적화 결과 저장, 확정된 버전을 원본으로 한 복사(새 버전은 `DRAFT`), 배정이 있는 `DRAFT` 버전의 삭제(`on delete cascade`), 배정이 있는 버전의 확정은 트리거에 걸리지 않는다(`docs/03-database.md` 3절).

**INV-D3 `CAP_CEU` 재작성.** 같은 트랜잭션에서 `PlanVersions.rewriteCapacity`를 부른다. 대상은 바꿔 쓴 월에서 **바꾸기 전이나 뒤에 배정이 있는** (월, 항로)이고, 값은 새 배정의 `Σ capacityCeu`다.

- 배정이 모두 사라진 (월, 항로)는 `CAP_CEU`를 `0`으로 쓴다. 지우지 않는다. 빈 합은 0이라는 정의 그대로이고, 배선이 그 항로를 비웠다는 사실이 수치에 남는다(지우면 직접 입력한 값과 구분할 수 없는 "값 없음"이 된다). 그 결과 `UTILIZATION`은 `null`(INV-K1)이다.
- 그 월에 배정이 한 번도 없던 (월, 항로)의 `CAP_CEU`는 건드리지 않는다. 배선 없이 직접 입력한 값이 남는다.
- `CAP_CEU`를 쓰는 곳은 `planning` 안의 `PlanLineWriter` 하나뿐이다(INV-P1 트리거도 그대로 적용된다).

**최적화 요청(`POST …/deployment/optimize`).**

- 검사 순서: `404`, `409`(INV-D2), `periods` 검사(`400`: 1~12개, 회계연도 안, 같은 월이 다시 나오면 뒤의 `periods[i]`), 문제 입력의 환율 누락(`422 fx-rate-missing`). 모두 `202` 전에 요청 처리 안에서 확인한다.
- 문제는 요청 처리 중에 읽기 전용 트랜잭션에서 만들고 작업에 넘긴다. 작업(`OPTIMIZE_DEPLOYMENT`, 파라미터 `planVersionId`, `periods`)은 최적화를 트랜잭션 밖에서 부른 뒤(HTTP 구현은 최대 120초), **트랜잭션 하나에서** `lockDraft`, 해 검증, 배정 바꿔 쓰기(`OPTIMIZER`), `CAP_CEU` 재작성을 한다. 그 사이에 버전이 확정되면 `409`와 같은 사유로 작업이 `FAILED`다.
- 바꿔 쓰는 월은 **요청한 월 전부**다. 해에 줄이 없는 요청 월은 배정이 모두 사라진다. 빈 해도 유효하다.

**문제 입력.**

| 항목 | 정한 것 |
| --- | --- |
| 월 | 요청의 월, 오름차순. 일수는 그 달의 일수 |
| 선박 | 활성 선박 전부, IMO 번호 순 |
| 항로 | 활성이면서 `roundVoyageDays`가 있는 항로 전부, 코드 순 |
| 수요 | (요청 월, 대상 항로)마다 계획 수치 `VOL_CEU`가 있으면 한 줄(값이 0이어도). `VOL_CEU` 줄이 없는 항로는 그 월의 수요가 없다 |
| CEU당 공헌이익 | `REV_FREIGHT` 줄과 비용 분류 `VOYAGE` 줄을 버전의 환율표로 **줄마다** USD 소수 2자리 `HALF_UP` 환산해 더하고, `(수입 − 비용) ÷ VOL_CEU`를 소수 2자리 `HALF_UP`(단가 지표의 자리수)으로 만든다. 음수일 수 있다. `VOL_CEU`가 0이면 0 |

- 환율은 수요가 있는 (월, 항로)의 `REV_FREIGHT`와 `VOYAGE` 비용 줄에만 필요하다. 없으면 `422 fx-rate-missing`이고 `errors`는 (월, 통화)마다 `No FX rate for EUR in 2027-04`, 월과 통화 순이다.
- 수요가 하나도 없거나 대상 선박·항로가 없어도 거부하지 않는다. 기준 휴리스틱은 빈 해를 낸다.
- 기준 휴리스틱은 다섯 단계 그대로다. 공헌이익이 음수인 항로에는 배정하지 않고(2단계), 0인 항로에는 정렬 순서대로 배정한다. 4단계의 내림은 두 비율을 각각 소수 2자리로 내림한 뒤 작은 값을 고르는 것과 같다.

**해 검증(어떤 구현이 냈든).** 저장 전에 `PUT`과 같은 검사를 한다. 다른 점: 월은 요청한 월이어야 하고, 선박과 항로는 문제에 있던 것이어야 하며, `voyages`는 0보다 커야 한다(`0`을 받지 않는다). 하나라도 어기면 아무것도 저장하지 않고 작업이 `FAILED`이며 배선 계획과 `CAP_CEU`는 그대로다. 사유는 `Optimizer result rejected: ` 뒤에 `pointer: message`를 `; `로 이은 것이다(`pointer`는 해의 `assignments[i]…`, 20개까지, `docs/01-architecture.md` 5절과 같은 방식). 예: `Optimizer result rejected: assignments[2].voyages: INV-D1: vessel 9000012 would sail 36.00 days in 2027-04, which has 30 days`. 해가 보낸 모르는 값은 되풀이하지 않는다.

**목적 함수 값.** 저장한 배정으로 `deployment`가 다시 계산한다. (월, 항로)마다 `공헌이익 × min(수요, Σ voyages × capacityCeu)`를 USD 소수 2자리 `HALF_UP`으로 만든 뒤 합한다. 엔진이 보낸 값은 쓰지 않는다(로그에만 남긴다). 쓰임은 작업 결과뿐이다.

**작업 결과.** `{"planVersionId": 1, "periods": ["2027-04"], "assignments": 3, "objective": "5700000.00"}`. `assignments`는 저장한 줄 수다.

**`GET /plan-versions/{id}/deployment`.** 버전이 없으면 `404`. 월, 선박 IMO 번호, 항로 코드 순이다. `voyages`와 `capacityCeu`는 소수 2자리다. `period`를 주면 그 월만이다. 버전의 상태는 보지 않는다.

## 8. 월 마감 (`performance`)

한 달의 실적을 확정하고 계획 대비 결과를 고정한다. 절차는 `docs/05-integration-batch.md`에 있다.

- **INV-C1** 마감된 월은 다시 마감할 수 없다(`409 period-closed`). 재오픈은 범위 밖이다.
- **INV-C2** 마감의 비교 대상은 `CONFIRMED` 버전이며 회계연도가 마감 월의 연도와 같아야 한다.
- **INV-C3** 직전 월이 마감되어 있어야 한다. 마감 이력이 하나도 없으면 어느 월이든 첫 마감이 될 수 있다.
- **INV-C4** 진행 중(`RECEIVING`, `STAGED`)인 적재 배치가 없어야 한다. 대사에 실패한 뒤 같은 원천과 피드로 성공한 적재가 없는 배치(`RECON_FAILED`)도 없어야 한다.
- **INV-C5** 차이 조회에 환율 누락이 없어야 한다.
- **INV-C6** 마감이 시작되면(`CLOSING`) 그 월의 실적 적재를 막는다(INV-A2). 마감이 실패하면 `period_close` 줄을 지워 월을 다시 연다. 애플리케이션이 시작할 때 `CLOSING`으로 남은 줄도 앞 프로세스의 실패한 마감으로 보고 지운다(`docs/05-integration-batch.md` 5절).
- **INV-C7** 마감 뒤 `close_variance`와 `close_kpi`는 바뀌지 않는다. 마감된 월의 차이와 지표 조회는 스냅샷에서 읽는다.

INV-C2부터 INV-C5까지를 어기면 `422 close-preconditions-failed`이고 `errors`에 어긴 조건을 모두 담는다.

구현 결정(M5):

- **검사 순서.** 본문 형식(`400`, `planVersionId`가 없음) → INV-C1(`409 period-closed`) → 없는 계획 버전(`400 validation-failed`, `pointer` `planVersionId`. 본문의 없는 참조이므로 `404`가 아니다) → 선행 조건(`422`). 선행 조건은 하나를 어겨도 나머지를 모두 검사한다.
- **INV-C1.** `CLOSED`뿐 아니라 `CLOSING`인 월(마감이 진행 중)에 다시 온 요청도 `409 period-closed`다. 같은 월의 요청 두 개가 동시에 검사를 통과하면 `period_close`에 먼저 줄을 넣은 쪽만 `202`이고 다른 쪽은 `409`다(`insert ... on conflict do nothing`. 기본 키 충돌이 `500`이 되지 않는다).
- **마감할 수 있는 달.** 끝난 달만 마감한다. 마감할 달이 현재 달(애플리케이션 `Clock`, UTC)이거나 그 뒤면 선행 조건 위반이다(`pointer` `period`). 실적이 아직 들어오는 달을 고정하지 않기 위해서다. INV-C2~C5와 함께 `errors`에 담는다.
- **INV-C2.** 상태가 `CONFIRMED`가 아닌 것과 회계연도가 다른 것을 따로 담는다(둘 다 `pointer` `planVersionId`).
- **INV-C3.** "직전 월"은 달력의 직전 월이다. 연도를 넘어도 같다(2027-01의 직전 월은 2026-12). 직전 월이 `CLOSED`여야 하고 `CLOSING`은 마감된 것이 아니다. "마감 이력"은 마감할 달이 아닌 다른 달의 `period_close` 줄(`CLOSING` 포함)이다. 그래서 첫 마감이 진행 중일 때 다른 달의 마감은 첫 마감으로 인정되지 않는다. `pointer`는 `period`다.
- **INV-C4.** 판정은 `integration`이 구현하는 포트 `performance.CloseBlockingLoads`가 한다(`docs/05-integration-batch.md` 5절). 막는 배치마다 `errors` 항목이 하나다(`pointer` 없음). `RECON_FAILED` 배치는 그 뒤에(배치 ID가 더 큰) 같은 원천과 피드의 `APPLIED` 배치가 있으면 막지 않는다. 적재 배치는 월과 무관하므로 어느 월의 마감이든 모든 원천과 피드의 배치를 본다.
- **INV-C5.** 마감할 달 전체(모든 항로)의 차이 조회에 환율이 없는 (월, 통화)마다 `errors` 항목이 하나다(`No FX rate for EUR in 2027-01`, `pointer` 없음).
- **차이 줄이 하나도 없는 달.** 마감할 수 있다. `close_variance`와 `close_kpi`에 줄이 없고, 마감 뒤의 조회도 마감 전처럼 빈 배열이다.
- **스냅샷의 범위.** 스냅샷은 마감의 비교 대상 버전(`period_close.plan_version_id`)에 대한 것이다. 마감된 달을 그 버전으로 조회하면 스냅샷에서 읽고, **다른 계획 버전으로 조회하면 현재 수치로 계산한다**(열린 달과 같다). 마감된 달의 실적은 INV-A2로 바뀌지 않으므로 이 계산도 그 버전의 계획이 바뀌지 않는 한 같은 값이다. `CLOSING`인 달은 아직 스냅샷이 없으므로 현재 수치로 계산한다.
- **스냅샷에서 읽는 값.** 차이 줄은 `close_variance`의 계획·실적 값에서 차이(`실적 − 계획`)와 차이율(`round((실적 − 계획) / abs(계획) * 100, 2)`, 계획이 0이면 `null`)을 기준 SQL과 같은 식으로 SQL에서 다시 계산한다. 항로를 지정한 지표 조회는 그 항로의 `close_kpi` 줄(`trade_id` = 그 항로), 전체 지표 조회는 `trade_id`가 `null`인 줄이다. 스냅샷에 없는 항로(그 달에 차이 줄이 없던 항로)는 줄이 없으므로 열린 달과 같이 빈 결과다.
