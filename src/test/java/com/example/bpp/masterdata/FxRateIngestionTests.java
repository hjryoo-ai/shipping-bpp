package com.example.bpp.masterdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.IngestOutcome.Applied;
import com.example.bpp.shared.IngestOutcome.Rejected;
import com.example.bpp.shared.IngestOutcome.Skipped;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.RejectReason;
import com.example.bpp.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class FxRateIngestionTests {

    private static final Instant T1 = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-02T00:00:00Z");

    @Autowired
    FxRateIngestion ingestion;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    long budget;

    @BeforeEach
    void rateSet() {
        budget = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null)).id();
    }

    @Test
    void insertsANewRate() {
        assertThat(ingestion.ingest(rate("EUR", "1.10000000", T1))).isEqualTo(new Applied(true));

        assertThat(fxRateSets.findRate(budget, Period.parse("2027-01"), "EUR")).hasValueSatisfying(
                value -> assertThat(value).isEqualByComparingTo("1.1"));
    }

    @Test
    @DisplayName("INV-L5 같은 환율을 다시 받으면 SKIPPED, 다른 값이면 덮어쓴다")
    void isIdempotentByValue() {
        assertThat(ingestion.ingest(rate("EUR", "1.1", T1))).isEqualTo(new Applied(true));
        assertThat(ingestion.ingest(rate("EUR", "1.10000000", T1))).isEqualTo(new Skipped());
        assertThat(ingestion.ingest(rate("EUR", "1.1", T2))).isEqualTo(new Skipped());
        assertThat(ingestion.ingest(rate("EUR", "1.12", T2))).isEqualTo(new Applied(false));

        assertThat(fxRateSets.listRates(budget)).singleElement().satisfies(
                rate -> assertThat(rate.rateToUsd()).isEqualByComparingTo("1.12"));
    }

    @Test
    void rejectsAnUnknownRateSet() {
        FxRateRecord record = new FxRateRecord("X/2027-01/EUR", T1, "FY2099-NONE", Period.parse("2027-01"), "EUR",
                new BigDecimal("1.1"));

        assertThat(ingestion.ingest(record))
                .isEqualTo(new Rejected(RejectReason.UNKNOWN_REFERENCE, "unknown FX rate set FY2099-NONE"));
    }

    @Test
    @DisplayName("INV-M1 잠긴 환율표의 환율은 받지 않는다(INVALID_PAYLOAD, rate set locked)")
    void rejectsARateOfALockedSet() {
        ingestion.ingest(rate("EUR", "1.1", T1));
        fxRateSets.lock(budget);

        IngestOutcome outcome = ingestion.ingest(rate("EUR", "1.2", T2));

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD, "rate set locked: FY2027-BUDGET"));
        assertThat(((Rejected) outcome).detail()).contains("rate set locked");
        assertThat(ingestion.ingest(rate("EUR", "1.1", T2))).isInstanceOf(Rejected.class);
        assertThat(fxRateSets.findRate(budget, Period.parse("2027-01"), "EUR")).hasValueSatisfying(
                value -> assertThat(value).isEqualByComparingTo("1.1"));
    }

    @Test
    void rejectsACurrencyThatIsNotIso4217() {
        assertThat(ingestion.ingest(rate("EURO", "1.1", T1)))
                .isEqualTo(new Rejected(RejectReason.INVALID_CURRENCY, "not an ISO 4217 currency code: EURO"));
        assertThat(ingestion.ingest(rate("ABC", "1.1", T1))).isInstanceOf(Rejected.class);
        assertThat(fxRateSets.listRates(budget)).isEmpty();
    }

    @Test
    void rejectsARateThatIsNotPositiveOrTooPrecise() {
        assertThat(ingestion.ingest(rate("EUR", "0", T1)))
                .isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD, "rateToUsd must be greater than 0"));
        assertThat(ingestion.ingest(rate("EUR", "-1.1", T1))).isInstanceOf(Rejected.class);
        assertThat(ingestion.ingest(rate("KRW", "0.000700001", T1))).isEqualTo(new Rejected(
                RejectReason.INVALID_PAYLOAD, "rateToUsd must have at most 11 integer digits and 8 decimals"));
        assertThat(ingestion.ingest(rate("KRW", "123456789012", T1))).isInstanceOf(Rejected.class);
        assertThat(fxRateSets.listRates(budget)).isEmpty();
    }

    @Test
    void rejectsMissingRequiredValuesInsteadOfThrowing() {
        assertThat(ingestion.ingest(new FxRateRecord(null, null, null, null, null, null))).isEqualTo(new Rejected(
                RejectReason.INVALID_PAYLOAD,
                "missing required field(s): sourceKey, updatedAt, fxRateSetCode, period, currency, rateToUsd"));
        assertThatThrownBy(() -> ingestion.ingest(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aRejectedRecordDoesNotUndoTheOthersOfTheSameTransaction() {
        List<IngestOutcome> outcomes = new ArrayList<>();

        transactions.executeWithoutResult(status -> {
            outcomes.add(ingestion.ingest(rate("EUR", "1.1", T1)));
            outcomes.add(ingestion.ingest(rate("EURO", "1.1", T1)));
            outcomes.add(ingestion.ingest(new FxRateRecord("x", T1, "NOPE", Period.parse("2027-01"), "EUR",
                    BigDecimal.ONE)));
            outcomes.add(ingestion.ingest(rate("KRW", "0.0007", T1)));
        });

        assertThat(outcomes).extracting(outcome -> outcome.getClass().getSimpleName())
                .containsExactly("Applied", "Rejected", "Rejected", "Applied");
        assertThat(fxRateSets.listRates(budget)).extracting(FxRateView::currency).containsExactly("EUR", "KRW");
    }

    private static FxRateRecord rate(String currency, String rateToUsd, Instant updatedAt) {
        return new FxRateRecord("FY2027-BUDGET/2027-01/" + currency, updatedAt, "FY2027-BUDGET",
                Period.parse("2027-01"), currency, new BigDecimal(rateToUsd));
    }
}
