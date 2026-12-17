package com.example.bpp.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.planning.PlanningTestData;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.IngestOutcome.Applied;
import com.example.bpp.shared.IngestOutcome.Rejected;
import com.example.bpp.shared.IngestOutcome.Skipped;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.RejectReason;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.voyage.VoyageIngestion;
import com.example.bpp.voyage.VoyageTestData;
import com.example.bpp.voyage.Voyages;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class ActualIngestionTests {

    private static final String CARGO = "CARGO";
    private static final long BATCH = 7;
    private static final Instant T1 = Instant.parse("2027-02-01T00:00:00Z");
    private static final Instant T2 = Instant.parse("2027-02-02T00:00:00Z");
    private static final Instant T3 = Instant.parse("2027-02-03T00:00:00Z");

    @Autowired
    ActualIngestion ingestion;

    @Autowired
    VoyageIngestion voyageIngestion;

    @Autowired
    Voyages voyages;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    PlanVersions planVersions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @BeforeEach
    void masterData() {
        new VoyageTestData(vessels, trades, jdbc).masterData();
        voyageIngestion.ingest(VoyageTestData.OPS, VoyageTestData.record("V-1", "EU2701A", VoyageTestData.T1));
    }

    // INV-A1

    @Test
    @DisplayName("INV-A1 같은 원천 키는 새 값, 오래된 시각, 같은 시각, 더 최신 시각 순으로 신규 반영, 건너뜀, 건너뜀, 덮어씀")
    void appliesOnlyANewerVersionOfTheSameSourceKey() {
        IngestOutcome created = ingestion.ingest(CARGO, volume("c-eu-vol-1", "5900", T2), 1);
        IngestOutcome older = ingestion.ingest(CARGO, volume("c-eu-vol-1", "1111", T1), 2);
        IngestOutcome same = ingestion.ingest(CARGO, volume("c-eu-vol-1", "2222", T2), 3);
        assertThat(stored("c-eu-vol-1")).isEqualTo("2027-01 KR-EU VOL_CEU 5900.0000 - - 2027-02-02T00:00:00Z 1");
        IngestOutcome newer = ingestion.ingest(CARGO, volume("c-eu-vol-1", "6100", T3), 4);

        assertThat(created).isEqualTo(new Applied(true));
        assertThat(older).isEqualTo(new Skipped());
        assertThat(same).isEqualTo(new Skipped());
        assertThat(newer).isEqualTo(new Applied(false));
        assertThat(stored("c-eu-vol-1")).isEqualTo("2027-01 KR-EU VOL_CEU 6100.0000 - - 2027-02-03T00:00:00Z 4");
        assertThat(count()).isEqualTo(1);
    }

    @Test
    @DisplayName("INV-A1 원천이 다르면 같은 원천 키라도 다른 줄이다")
    void theSameSourceKeyOfAnotherSourceIsAnotherLine() {
        assertThat(ingestion.ingest(CARGO, volume("k-1", "1", T1), BATCH)).isEqualTo(new Applied(true));
        assertThat(ingestion.ingest("OPS", volume("k-1", "2", T1), BATCH)).isEqualTo(new Applied(true));

        assertThat(count()).isEqualTo(2);
    }

    @Test
    @DisplayName("INV-A1 더 최신 버전은 다른 월, 항로, 계정, 항차로 옮길 수 있다")
    void aNewerVersionMayMoveTheLine() {
        ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH);

        IngestOutcome moved = ingestion.ingest(CARGO, new ActualRecord("k-1", T2, false, Period.parse("2027-02"),
                "KR-NA", "EU2701A", "REV_FREIGHT", new BigDecimal("250.5"), "USD"), BATCH);

        assertThat(moved).isEqualTo(new Applied(false));
        assertThat(stored("k-1")).isEqualTo("2027-02 KR-NA REV_FREIGHT 250.5000 USD EU2701A 2027-02-02T00:00:00Z 7");
    }

    @Test
    void theUpsertIsTheReferenceStatement() {
        // ActualUpsertSqlTests compares the statement text; this checks the database runs it as written.
        assertThat(ingestion.ingest(CARGO, volume("k-1", "1", T1), BATCH)).isEqualTo(new Applied(true));
        assertThat(jdbc.sql("select load_batch_id from actual_line").query(Long.class).single()).isEqualTo(BATCH);
    }

    // INV-A2

    @Test
    @DisplayName("INV-A2 마감 중(CLOSING)인 월의 실적은 받지 않는다")
    void rejectsALineOfAClosingMonth() {
        close("2027-01", "CLOSING");

        assertThat(ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH))
                .isEqualTo(new Rejected(RejectReason.PERIOD_CLOSED, "period 2027-01 is closing or closed"));
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("INV-A2 마감된(CLOSED) 월의 실적은 받지 않는다")
    void rejectsALineOfAClosedMonth() {
        close("2027-01", "CLOSED");

        assertThat(ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH))
                .isEqualTo(new Rejected(RejectReason.PERIOD_CLOSED, "period 2027-01 is closing or closed"));
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("INV-A2 저장된 줄이 닫힌 월에 있으면 열린 월로 옮기는 수정도 받지 않는다")
    void refusesToMoveALineOutOfAClosedMonth() {
        ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH);
        close("2027-01", "CLOSED");

        IngestOutcome outcome = ingestion.ingest(CARGO,
                new ActualRecord("k-1", T2, false, Period.parse("2027-02"), "KR-EU", null, "VOL_CEU",
                        new BigDecimal("200"), null), BATCH);

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.PERIOD_CLOSED, "period 2027-01 is closing or closed"));
        assertThat(stored("k-1")).startsWith("2027-01 KR-EU VOL_CEU 100.0000 ");
    }

    @Test
    @DisplayName("INV-A2 저장된 줄이 마감 중인 월에 있으면 덮어쓰지 않는다")
    void refusesToOverwriteALineOfAClosingMonth() {
        ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH);
        close("2027-01", "CLOSING");

        assertThat(ingestion.ingest(CARGO, volume("k-1", "200", T2), BATCH)).isInstanceOf(Rejected.class);
        assertThat(stored("k-1")).startsWith("2027-01 KR-EU VOL_CEU 100.0000 ");
    }

    @Test
    @DisplayName("INV-A2 열린 월의 줄을 닫힌 월로 옮기는 수정도 받지 않는다")
    void refusesToMoveALineIntoAClosedMonth() {
        ingestion.ingest(CARGO, new ActualRecord("k-1", T1, false, Period.parse("2027-02"), "KR-EU", null,
                "VOL_CEU", new BigDecimal("100"), null), BATCH);
        close("2027-01", "CLOSED");

        assertThat(ingestion.ingest(CARGO, volume("k-1", "200", T2), BATCH))
                .isEqualTo(new Rejected(RejectReason.PERIOD_CLOSED, "period 2027-01 is closing or closed"));
        assertThat(stored("k-1")).startsWith("2027-02 ");
    }

    @Test
    @DisplayName("INV-A2 닫힌 월이 먼저다: 이미 반영된 레코드를 다시 받아도 SKIPPED가 아니라 REJECTED")
    void aClosedMonthRejectsEvenARecordAlreadyApplied() {
        ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH);
        close("2027-01", "CLOSED");

        assertThat(ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH)).isInstanceOf(Rejected.class);
    }

    @Test
    @DisplayName("INV-A2 다른 월이 닫혀 있어도 열린 월의 실적은 받는다")
    void acceptsALineOfAnOpenMonthNextToAClosedOne() {
        close("2027-01", "CLOSED");

        assertThat(ingestion.ingest(CARGO, new ActualRecord("k-1", T1, false, Period.parse("2027-02"), "KR-EU", null,
                "VOL_CEU", new BigDecimal("100"), null), BATCH)).isEqualTo(new Applied(true));
    }

    // INV-A3

    @Test
    @DisplayName("INV-A3 모르는 항로, 계정, 항차를 가리키면 받지 않는다")
    void rejectsUnknownReferences() {
        IngestOutcome outcome = ingestion.ingest(CARGO, new ActualRecord("k-1", T1, false, Period.parse("2027-01"),
                "KR-XX", "XX9999", "VOL_XXX", new BigDecimal("1"), null), BATCH);

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.UNKNOWN_REFERENCE,
                "unknown trade KR-XX, account VOL_XXX, voyage XX9999"));
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("INV-A3 모르는 항차 하나만으로도 받지 않는다")
    void rejectsAnUnknownVoyage() {
        assertThat(ingestion.ingest(CARGO, new ActualRecord("k-1", T1, false, Period.parse("2027-01"), "KR-EU",
                "EU9999Z", "VOL_CEU", new BigDecimal("1"), null), BATCH))
                .isEqualTo(new Rejected(RejectReason.UNKNOWN_REFERENCE, "unknown voyage EU9999Z"));
    }

    @Test
    @DisplayName("INV-A3 항차 번호가 있으면 그 항차에 연결하고, null이면 연결하지 않는다")
    void linksTheVoyageByItsNumber() {
        ingestion.ingest(CARGO, new ActualRecord("k-1", T1, false, Period.parse("2027-01"), "KR-EU", "EU2701A",
                "VOL_CEU", new BigDecimal("1"), null), BATCH);
        ingestion.ingest(CARGO, volume("k-2", "2", T1), BATCH);

        long voyageId = voyages.findByVoyageNo("EU2701A").orElseThrow().id();
        assertThat(voyageIdOf("k-1")).isEqualTo(String.valueOf(voyageId));
        assertThat(voyageIdOf("k-2")).isEqualTo("-");
    }

    // INV-A4

    @Test
    @DisplayName("INV-A4 MONEY 계정에 통화가 없으면 받지 않는다")
    void rejectsAnAmountWithoutCurrency() {
        assertThat(ingestion.ingest(CARGO, amount("k-1", "REV_FREIGHT", "100", null), BATCH))
                .isEqualTo(new Rejected(RejectReason.INVALID_CURRENCY, "currency is required for MONEY account REV_FREIGHT"));
    }

    @Test
    @DisplayName("INV-A4 수량 계정에 통화가 있으면 받지 않는다")
    void rejectsAQuantityWithCurrency() {
        assertThat(ingestion.ingest(CARGO, amount("k-1", "VOL_CEU", "100", "USD"), BATCH))
                .isEqualTo(new Rejected(RejectReason.INVALID_CURRENCY,
                        "account VOL_CEU is not MONEY and takes no currency: USD"));
    }

    @Test
    @DisplayName("INV-A4 ISO 4217 코드가 아니거나 기본 소수 자리가 없는 통화는 받지 않는다")
    void rejectsACurrencyThatIsNotUsable() {
        assertThat(ingestion.ingest(CARGO, amount("k-1", "COST_PORT", "100", "usd"), BATCH))
                .isEqualTo(new Rejected(RejectReason.INVALID_CURRENCY,
                        "not an ISO 4217 currency code with fraction digits: usd"));
        assertThat(ingestion.ingest(CARGO, amount("k-2", "COST_PORT", "100", "ABC"), BATCH)).isInstanceOf(Rejected.class);
        assertThat(ingestion.ingest(CARGO, amount("k-3", "COST_PORT", "100", "XXX"), BATCH)).isInstanceOf(Rejected.class);
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("INV-A4 금액은 통화의 소수 자리로 HALF_UP 정규화해 저장한다")
    void normalizesAmountsToTheCurrencyDigits() {
        assertThat(ingestion.ingest(CARGO, amount("k-1", "COST_CARGO", "340000123.5", "KRW"), BATCH))
                .isEqualTo(new Applied(true));
        assertThat(ingestion.ingest(CARGO, amount("k-2", "COST_PORT", "100.005", "EUR"), BATCH))
                .isEqualTo(new Applied(true));

        assertThat(stored("k-1")).startsWith("2027-01 KR-EU COST_CARGO 340000124.0000 KRW ");
        assertThat(stored("k-2")).startsWith("2027-01 KR-EU COST_PORT 100.0100 EUR ");
    }

    // INV-A5

    @Test
    @DisplayName("INV-A5 실적 값은 음수일 수 있다")
    void acceptsNegativeValues() {
        assertThat(ingestion.ingest(CARGO, amount("k-1", "REV_FREIGHT", "-2.625", "USD"), BATCH))
                .isEqualTo(new Applied(true));
        assertThat(ingestion.ingest(CARGO, volume("k-2", "-600", T1), BATCH)).isEqualTo(new Applied(true));

        assertThat(stored("k-1")).startsWith("2027-01 KR-EU REV_FREIGHT -2.6300 USD ");
        assertThat(stored("k-2")).startsWith("2027-01 KR-EU VOL_CEU -600.0000 ");
    }

    // INV-A6

    @Test
    @DisplayName("INV-A6 저장된 줄보다 최신인 삭제 알림만 줄을 지운다")
    void deletesOnlyWhenTheDeletionIsNewer() {
        ingestion.ingest(CARGO, volume("k-1", "100", T2), BATCH);

        assertThat(ingestion.ingest(CARGO, deletion("k-1", T1), BATCH)).isEqualTo(new Skipped());
        assertThat(ingestion.ingest(CARGO, deletion("k-1", T2), BATCH)).isEqualTo(new Skipped());
        assertThat(count()).isEqualTo(1);
        assertThat(ingestion.ingest(CARGO, deletion("k-1", T3), BATCH)).isEqualTo(new Applied(false));

        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("INV-A6 지울 줄이 없는 삭제 알림은 SKIPPED")
    void skipsTheDeletionOfALineThatDoesNotExist() {
        assertThat(ingestion.ingest(CARGO, deletion("k-404", T1), BATCH)).isEqualTo(new Skipped());
        assertThat(ingestion.ingest(CARGO, deletion("k-404", T1), BATCH)).isEqualTo(new Skipped());
    }

    @Test
    @DisplayName("INV-A6 닫힌 월의 줄은 삭제 알림으로도 지우지 않는다")
    void refusesToDeleteALineOfAClosedMonth() {
        ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH);
        close("2027-01", "CLOSED");

        assertThat(ingestion.ingest(CARGO, deletion("k-1", T2), BATCH))
                .isEqualTo(new Rejected(RejectReason.PERIOD_CLOSED, "period 2027-01 is closing or closed"));
        assertThat(count()).isEqualTo(1);
    }

    @Test
    @DisplayName("INV-A6 삭제 알림의 월이 마감 중이면 받지 않는다")
    void refusesADeletionThatNamesAClosingMonth() {
        ingestion.ingest(CARGO, new ActualRecord("k-1", T1, false, Period.parse("2027-02"), "KR-EU", null,
                "VOL_CEU", new BigDecimal("100"), null), BATCH);
        close("2027-01", "CLOSING");

        IngestOutcome outcome = ingestion.ingest(CARGO, new ActualRecord("k-1", T2, true, Period.parse("2027-01"),
                null, null, null, null, null), BATCH);

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.PERIOD_CLOSED, "period 2027-01 is closing or closed"));
        assertThat(count()).isEqualTo(1);
    }

    // Payload

    @Test
    void rejectsMissingRequiredValuesInsteadOfThrowing() {
        ActualRecord empty = new ActualRecord(null, null, null, null, null, null, null, null, null);

        assertThat(ingestion.ingest(CARGO, empty, BATCH)).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD,
                "missing required field(s): sourceKey, updatedAt, period, tradeCode, accountCode, value"));
        assertThat(ingestion.ingest(CARGO, new ActualRecord(null, null, true, null, null, null, null, null, null), BATCH))
                .isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD, "missing required field(s): sourceKey, updatedAt"));
    }

    @Test
    void rejectsAQuantityWithMoreThanFourDecimals() {
        assertThat(ingestion.ingest(CARGO, volume("k-1", "1.00005", T1), BATCH))
                .isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD, "value must have at most 4 decimals"));
        assertThat(ingestion.ingest(CARGO, volume("k-2", "1.12340000", T1), BATCH)).isEqualTo(new Applied(true));
    }

    @Test
    void rejectsAValueTooLargeForTheColumn() {
        assertThat(ingestion.ingest(CARGO, volume("k-1", "1000000000000000", T1), BATCH))
                .isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD, "value must have at most 15 integer digits"));
        assertThat(ingestion.ingest(CARGO, volume("k-2", "999999999999999.9999", T1), BATCH))
                .isEqualTo(new Applied(true));
    }

    @Test
    void rejectsASourceKeyTooLongForTheColumn() {
        assertThat(ingestion.ingest(CARGO, volume("k".repeat(101), "1", T1), BATCH))
                .isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD, "sourceKey must be at most 100 characters"));
    }

    @Test
    void rejectsABlankSourceSystemAsAProgrammingError() {
        assertThatThrownBy(() -> ingestion.ingest("", volume("k-1", "1", T1), BATCH))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // Isolation inside the caller's transaction

    @Test
    void aRejectedRecordDoesNotUndoTheOthersOfTheSameTransaction() {
        close("2026-12", "CLOSED");
        List<IngestOutcome> outcomes = new ArrayList<>();

        transactions.executeWithoutResult(status -> {
            outcomes.add(ingestion.ingest(CARGO, volume("k-1", "100", T1), BATCH));
            outcomes.add(ingestion.ingest(CARGO, new ActualRecord("k-2", T1, false, Period.parse("2026-12"), "KR-EU",
                    null, "VOL_CEU", new BigDecimal("1"), null), BATCH));
            outcomes.add(ingestion.ingest(CARGO, amount("k-3", "REV_FREIGHT", "1", null), BATCH));
            outcomes.add(ingestion.ingest(CARGO, new ActualRecord(null, null, null, null, null, null, null, null, null),
                    BATCH));
            outcomes.add(ingestion.ingest(CARGO, volume("k-5", "500", T1), BATCH));
        });

        assertThat(outcomes).extracting(outcome -> outcome.getClass().getSimpleName())
                .containsExactly("Applied", "Rejected", "Rejected", "Rejected", "Applied");
        assertThat(sourceKeys()).containsExactly("k-1", "k-5");
    }

    @Test
    void aVoyageDeletedConcurrentlyIsARejectionNotAFailedTransaction() throws Exception {
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            // Transaction A deletes the voyage and holds its row lock.
            Future<IngestOutcome> deletion = threads.submit(() -> transactions.execute(status -> {
                IngestOutcome outcome = voyageIngestion.ingest(VoyageTestData.OPS,
                        VoyageTestData.deletion("V-1", VoyageTestData.T2));
                deleted.countDown();
                await(release);
                return outcome;
            }));
            assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue();

            // Transaction B still sees the voyage, so its line passes INV-A3 and then waits on A's lock.
            Future<List<IngestOutcome>> lines = threads.submit(() -> transactions.execute(status -> List.of(
                    ingestion.ingest(CARGO, new ActualRecord("k-1", T1, false, Period.parse("2027-01"), "KR-EU",
                            "EU2701A", "VOL_CEU", new BigDecimal("1"), null), BATCH),
                    ingestion.ingest(CARGO, volume("k-2", "2", T1), BATCH))));
            awaitALockWait();
            release.countDown();

            assertThat(deletion.get(10, TimeUnit.SECONDS)).isEqualTo(new Applied(false));
            assertThat(lines.get(10, TimeUnit.SECONDS)).containsExactly(
                    new Rejected(RejectReason.UNKNOWN_REFERENCE, "unknown voyage EU2701A"),
                    new Applied(true));
        }
        assertThat(sourceKeys()).containsExactly("k-2");
    }

    private void awaitALockWait() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            long waiting = jdbc.sql("""
                            select count(*) from pg_stat_activity
                            where datname = current_database() and wait_event_type = 'Lock'
                            """)
                    .query(Long.class).single();
            if (waiting > 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("The second transaction never waited for the voyage row lock");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    // Data

    private static ActualRecord volume(String sourceKey, String value, Instant updatedAt) {
        return new ActualRecord(sourceKey, updatedAt, false, Period.parse("2027-01"), "KR-EU", null, "VOL_CEU",
                new BigDecimal(value), null);
    }

    private static ActualRecord amount(String sourceKey, String account, String value, String currency) {
        return new ActualRecord(sourceKey, T1, false, Period.parse("2027-01"), "KR-EU", null, account,
                new BigDecimal(value), currency);
    }

    private static ActualRecord deletion(String sourceKey, Instant updatedAt) {
        return new ActualRecord(sourceKey, updatedAt, true, null, null, null, null, null, null);
    }

    /** A {@code period_close} row; M5 writes these, the test writes them directly. */
    private void close(String period, String status) {
        PlanningTestData plans = new PlanningTestData(trades, fxRateSets, planVersions, jdbc);
        long rates = plans.fxRateSet("RATES-" + period);
        long version = plans.draft("FY-" + period, rates);
        boolean closed = status.equals("CLOSED");
        jdbc.sql("""
                        insert into period_close (period, status, plan_version_id, closed_by, closed_at)
                        values (:period, :status, :version, :closedBy, :closedAt)
                        """)
                .param("period", Period.parse(period).firstDay())
                .param("status", status)
                .param("version", version)
                .param("closedBy", closed ? "closer" : null, Types.VARCHAR)
                .param("closedAt", closed ? T1.atOffset(ZoneOffset.UTC) : null, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    /** {@code yyyy-MM trade account value currency voyageNo sourceUpdatedAt loadBatchId}; {@code -} for none. */
    private String stored(String sourceKey) {
        return jdbc.sql("""
                        select to_char(l.period, 'YYYY-MM') || ' ' || t.code || ' ' || a.code || ' ' || l.value
                               || ' ' || coalesce(l.currency, '-') || ' ' || coalesce(v.voyage_no, '-')
                               || ' ' || to_char(l.source_updated_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
                               || ' ' || l.load_batch_id
                        from actual_line l
                        join trade t on t.id = l.trade_id
                        join account a on a.id = l.account_id
                        left join voyage v on v.id = l.voyage_id
                        where l.source_system = 'CARGO' and l.source_key = :sourceKey
                        """)
                .param("sourceKey", sourceKey)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    /** The linked voyage id as text; {@code -} when the line has none. */
    private String voyageIdOf(String sourceKey) {
        return jdbc.sql("select coalesce(voyage_id::text, '-') from actual_line where source_key = :sourceKey")
                .param("sourceKey", sourceKey)
                .query(String.class)
                .single();
    }

    private List<String> sourceKeys() {
        return jdbc.sql("select source_key from actual_line order by source_key").query(String.class).list();
    }

    private long count() {
        return jdbc.sql("select count(*) from actual_line").query(Long.class).single();
    }
}
