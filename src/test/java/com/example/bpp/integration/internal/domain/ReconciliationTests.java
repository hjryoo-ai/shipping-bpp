package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReconciliationTests {

    @Test
    @DisplayName("INV-L1 건수와 합계가 정확히 같으면 대사가 맞는다(자리수는 보지 않는다)")
    void reconcilesWhenCountAndTotalMatch() {
        assertThat(Reconciliation.mismatch(Feed.ACTUALS, staging(5, "16843800"), control(5, "16843800.00"))).isEmpty();
        assertThat(Reconciliation.mismatch(Feed.FX_RATES, staging(2, "1.1007"), control(2, "1.10070000"))).isEmpty();
    }

    @Test
    @DisplayName("INV-L1 건수나 합계가 다르면 대사 실패다")
    void failsOnACountOrTotalMismatch() {
        assertThat(Reconciliation.mismatch(Feed.ACTUALS, staging(5, "16843800"), control(5, "16843801")))
                .contains("received total 16843800, control says 16843801");
        assertThat(Reconciliation.mismatch(Feed.ACTUALS, staging(4, "16843800"), control(5, "16843801")))
                .contains("received 4 records, control says 5; received total 16843800, control says 16843801");
        assertThat(Reconciliation.mismatch(Feed.FX_RATES, staging(1, "1.10000001"), control(1, "1.1"))).isPresent();
    }

    @Test
    @DisplayName("INV-L1 VOYAGES는 건수만 대조한다")
    void voyagesCompareTheCountOnly() {
        assertThat(Reconciliation.mismatch(Feed.VOYAGES, staging(3, "0"), new FeedControl(3, null))).isEmpty();
        assertThat(Reconciliation.mismatch(Feed.VOYAGES, staging(3, "0"), control(3, "99"))).isEmpty();
        assertThat(Reconciliation.mismatch(Feed.VOYAGES, staging(3, "0"), new FeedControl(2, null))).isPresent();
    }

    @Test
    @DisplayName("INV-L1 대조값이 없거나 합계가 없으면 대사 실패다")
    void failsWithoutControlValues() {
        assertThat(Reconciliation.mismatch(Feed.ACTUALS, staging(0, "0"), null)).contains("No readable control values");
        assertThat(Reconciliation.mismatch(Feed.ACTUALS, staging(1, "1"), new FeedControl(1, null)))
                .contains("control valueTotal is missing");
    }

    private static StagingResult staging(int count, String total) {
        return new StagingResult(List.of(), count, new BigDecimal(total));
    }

    private static FeedControl control(int count, String total) {
        return new FeedControl(count, new BigDecimal(total));
    }
}
