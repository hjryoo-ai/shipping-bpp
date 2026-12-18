---
paths:
  - "src/main/java/**/internal/web/**"
  - "docs/openapi.yaml"
  - "docs/04-api.md"
---

# 웹 API 규칙

계약은 `docs/openapi.yaml`이다. 계약을 바꾸려면 yaml을 먼저 고치고 그다음 코드를 고친다.

## 컨트롤러

- 컨트롤러는 입력 검증, 서비스 호출, 응답 변환만 한다. 업무 규칙과 SQL을 넣지 않는다.
- 메서드 이름은 계약의 `operationId`와 같게 한다.
- 권한은 메서드에 `@PreAuthorize("hasAuthority('SCOPE_<scope>')")`로 적는다. scope는 계약의 `security`와 같아야 한다. 요청 매핑 메서드마다 붙이고, 표현식에서 메서드 인자(`#id`)를 쓰지 않는다. 인자 변환 전에 평가되기 때문이다(`docs/01-architecture.md` 7절).
- 예외를 컨트롤러에서 잡지 않는다. `platform`의 `@RestControllerAdvice`가 Problem Details로 바꾼다.

## 요청과 응답

- 요청과 응답은 `internal/web`의 `record`. 엔터티와 다른 모듈의 내부 타입을 내보내지 않는다.
- 요청 `record`에 Bean Validation 애너테이션을 붙이고 파라미터에 `@Valid`를 붙인다. 형식 검증만 여기서 한다. 업무 규칙(`INV-…`)은 서비스가 검사한다.
- 소수는 문자열로 주고받는다. 출력 자리수는 금액 2, 수량 2, 비율 지표 4, 차이율 2, 환율 8.
- 월은 `yyyy-MM`, 시각은 ISO-8601 UTC.
- 본문에서 다른 자원은 자연 키로 가리킨다: `tradeCode`, `accountCode`, `vesselImoNumber`.
- 필드 이름은 계약과 글자까지 같아야 한다. 계약에 없는 필드를 더하지 않는다.

## 상태 코드

- 생성 `201`, 본문 없는 변경 `204`, 비동기 작업 `202`와 `Location` 헤더.
- 오류 코드는 `docs/01-architecture.md` 8절의 표만 쓴다. 새 코드가 필요하면 그 표를 먼저 고친다.
- 검증 오류는 `errors` 배열에 위치(`pointer`)와 사유를 모두 담는다. 첫 오류에서 멈추지 않는다.

## Jackson

- Spring Boot 4는 Jackson 3을 쓴다. 패키지는 `tools.jackson`이다. Jackson 2 예제를 그대로 옮기지 않는다.
- 소수의 문자열 직렬화는 `platform`의 전역 설정 한 곳에서 한다. 필드마다 애너테이션을 붙이지 않는다.
