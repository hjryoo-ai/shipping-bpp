---
paths:
  - "src/main/java/com/example/bpp/integration/**"
  - "src/test/java/com/example/bpp/integration/**"
  - "src/test/resources/fixtures/inbox/**"
---

# 연계와 적재 규칙

설계는 `docs/05-integration-batch.md`다. 표준 수신 계약의 필드와 대조 규칙은 그 문서가 기준이다.

## 경계

- 외부 시스템 호출은 이 모듈에만 둔다.
- 이 모듈은 업무 테이블(`voyage`, `actual_line`, `fx_rate` 등)에 직접 쓰지 않는다. 소유 모듈의 반영 API(`VoyageIngestion`, `ActualIngestion`, `FxRateIngestion`)를 호출한다.
- 실제 원천 시스템의 API를 추측해서 만들지 않는다. 어댑터는 파일과 HTTP 두 종류이고, HTTP 형식은 이 프로젝트가 정한 것이다.

## 적재

- 받은 원본은 파싱하기 전에 `stg_record`에 그대로 저장한다.
- 대사(건수와 합계)가 정확히 맞지 않으면 한 건도 반영하지 않고 배치를 `RECON_FAILED`로 끝낸다.
- 한 건의 실패가 배치를 멈추지 않는다. 건별 결과(`APPLIED`, `SKIPPED`, `REJECTED`와 사유)를 남긴다.
- 반영은 `RECEIVED` 상태의 레코드만 읽는다. 재시작과 재실행이 안전해야 한다.
- 커서는 배치가 `APPLIED`가 된 뒤에만 저장한다.
- 같은 원천과 피드의 적재는 동시에 하나만 돈다.

## HTTP 호출

- 클라이언트는 `@HttpExchange` 인터페이스로 선언한다.
- 모든 호출에 연결과 읽기 제한 시간을 둔다. 값은 `docs/05-integration-batch.md`.
- 5xx와 입출력 오류만 다시 시도한다. 4xx는 다시 시도하지 않는다.
- 재시도용 라이브러리를 새로 더하지 않는다.
- 외부에서 받은 계산 결과(최적화 응답)는 저장 전에 불변 규칙으로 검증한다.

## Spring Batch

- 적재 잡만 Spring Batch를 쓴다. 월 마감은 쓰지 않는다.
- Spring Batch 6의 API는 5와 다르다. 예전 예제를 옮기지 말고 현재 참조 문서를 확인한다.

## 오류 메시지

- 예외 메시지에 하위 예외의 원문 메시지를 이어 붙이지 않는다. 하위 예외는 `cause`로만 연결한다. 작업 실패 사유(`errorMessage`)와 거부 상세(`reject_detail`)는 API로 나간다.
- 메시지에 URL, 호스트, 계정 정보, 커서, 파일 경로, SQL, 원본 레코드, 응답 본문을 넣지 않는다. 피드, 시도 횟수, 상태 코드, 예외 종류처럼 직접 고른 사실만 넣는다.
- 작업 실패 사유의 규칙은 `docs/01-architecture.md` 5절이다. 사용자에게 보여도 되는 예외는 `platform.UserVisibleMessage`를 구현한다.

## 로그

- 배치 ID와 작업 ID를 MDC에 넣는다.
- 원본 페이로드 전체를 로그에 남기지 않는다. `sourceKey`와 거부 사유만 남긴다.
