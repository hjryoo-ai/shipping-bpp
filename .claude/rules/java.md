---
paths:
  - "src/**/*.java"
---

# Java 코드 규칙

## 언어 기능

- Java 27 문법을 쓰되 프리뷰와 인큐베이터 기능은 쓰지 않는다.
- 값과 DTO는 `record`. 검증은 compact 생성자에서 한다.
- 닫힌 분류는 `sealed interface`와 `record` 구현체로 만들고, 분기는 `switch` 패턴 매칭으로 한다. `default` 분기를 넣지 않는다. 구현체가 늘면 컴파일 오류로 드러나야 한다.
- 쓰지 않는 패턴 변수는 `_`로 쓴다. 예: `case Quantity _ -> null`.
- 창 단위 계산(누계, 이동 평균)은 Stream Gatherers를 쓴다.
- 자체 컨텍스트 전달은 `ScopedValue`. `ThreadLocal`을 새로 만들지 않는다.
- `var`는 오른쪽에서 타입이 분명할 때만 쓴다.

## 숫자와 시간

- `BigDecimal`은 문자열이나 정수에서 만든다. `new BigDecimal(double)`과 `BigDecimal.valueOf(double)`을 쓰지 않는다.
- `BigDecimal` 비교는 `compareTo`. `equals`는 자리수까지 비교하므로 쓰지 않는다.
- 나눗셈에는 항상 자리수와 `RoundingMode.HALF_UP`을 준다. 자리수는 `docs/02-domain-model.md`의 반올림 표를 따른다.
- 금액은 `Money`로 다룬다. 메서드 인자와 반환에 통화 없는 금액 `BigDecimal`을 쓰지 않는다.
- 월은 `Period`, 날짜는 `LocalDate`, 시각은 `Instant`. `Date`, `Calendar`, `LocalDateTime`을 쓰지 않는다.
- 현재 시각은 주입받은 `Clock`으로 얻는다.

## 구조

- 모듈 최상위 패키지에는 공개 인터페이스와 `record`만 둔다. 구현은 `internal` 아래에 패키지 전용(package-private)으로 둔다.
- 의존성은 생성자로 주입한다. 필드 주입과 세터 주입을 쓰지 않는다.
- 이름: `…Controller`, `…Service`, `…Repository`, `…Request`, `…Response`, `…Tests`.
- 트랜잭션 경계는 `internal/domain`의 서비스에 `@Transactional`로 둔다. 컨트롤러와 리포지토리에는 두지 않는다.
- 업무 규칙 위반은 `shared`의 `DomainException` 계층으로 던진다. `IllegalStateException`으로 업무 오류를 표현하지 않는다.
- `null`을 돌려주는 대신 `Optional`을 돌려준다. 인자와 필드에는 `Optional`을 쓰지 않는다.
- 컬렉션은 불변으로 돌려준다(`List.copyOf`, `Stream.toList()`).

## 주석과 로그

- 주석과 로그 메시지는 영어.
- Javadoc은 모듈의 공개 API에만 쓴다. 무엇을 보장하는지와 관련 불변 규칙 번호를 적는다.
- 로그는 SLF4J의 자리표시자(`{}`)로 쓴다. 문자열 연결을 쓰지 않는다.
- 토큰, 비밀번호, 원본 페이로드 전체를 로그에 남기지 않는다.
