---
paths:
  - "src/test/**"
---

# 테스트 규칙

전략과 골든 값은 `docs/06-testing.md`다.

- 클래스 이름은 `…Tests`. 메서드 이름은 동작을 설명하는 영어 문장(`rejectsLineChangeOnConfirmedVersion`).
- 불변 규칙을 확인하는 테스트는 `@DisplayName`을 규칙 번호로 시작한다. 예: `@DisplayName("INV-P1 확정된 버전의 수치는 바꿀 수 없다")`.
- 계산 결과는 골든 값과 문자열까지 같은지 확인한다. API 테스트는 JSON 문자열을, 단위 테스트는 `toPlainString()`을 비교한다.
- 값이 같은지만 볼 때는 AssertJ의 `isEqualByComparingTo`를 쓴다. `BigDecimal`에 `isEqualTo`를 쓰지 않는다.
- 통합 테스트의 DB는 Testcontainers의 PostgreSQL이다. 컨테이너는 `TestcontainersConfiguration` 하나를 공유한다. 인메모리 DB로 바꾸지 않는다.
- 테스트는 자기 데이터를 직접 넣는다. 다른 테스트가 남긴 데이터에 기대지 않는다. 골든 데이터가 필요하면 `fixtures/golden-2027-01.sql`을 그 테스트에서 불러온다.
- 시간은 고정된 `Clock`으로 준다.
- 엔드포인트마다 토큰 없음(`401`), scope 없음(`403`), 성공을 확인한다. JWT는 `spring-security-test`의 `jwt()`로 만든다.
- 엔드포인트마다 `OpenApiContract`로 계약 일치를 확인한다.
- 외부 HTTP는 이미 있는 도구(`MockRestServiceServer` 등)로 흉내 낸다. 테스트용 라이브러리를 새로 더하지 않는다.
- 실패한 테스트를 지우거나 `@Disabled`로 끄거나 기대값을 실제 값에 맞춰 고치지 않는다. 기대값이 틀렸다고 판단되면 멈추고 근거와 함께 보고한다.
- 골든 데이터와 기대값을 바꾸지 않는다. 바꿔야 하면 `docs/06-testing.md`를 먼저 고친다.
