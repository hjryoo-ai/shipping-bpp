package com.example.bpp.performance.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.performance.internal.persistence.VoyageResultRepository.AccountSum;
import com.example.bpp.voyage.VoyageStatus;
import com.example.bpp.voyage.VoyageView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link VoyageResultService#figures} without Spring ({@code docs/02-domain-model.md} section 6). */
class VoyageFiguresTests {

    /** 30 days from departure to arrival. */
    private static final VoyageView VOYAGE = new VoyageView(1, "EU2701A", 1, "9000001", 1, "KR-EU", null, null,
            LocalDate.parse("2027-01-06"), LocalDate.parse("2027-02-05"), VoyageStatus.SAILING);

    @Test
    void calculatesTheExampleOfTheTestingDocument() {
        VoyageFigures figures = VoyageResultService.figures(List.of(
                sum("REV_FREIGHT", "3000000"), sum("COST_BUNKER", "540000"), sum("COST_PORT", "80000"),
                sum("COST_CANAL", "250000"), sum("COST_CHARTER", "1200000"), sum("VOL_CEU", "5200")),
                KpiTestAccounts.BY_CODE, VOYAGE, 6500);

        assertThat(figures.revenue().amount().toPlainString()).isEqualTo("3000000.00");
        assertThat(figures.voyageCost().amount().toPlainString()).isEqualTo("870000.00");
        assertThat(figures.vesselCost().amount().toPlainString()).isEqualTo("1200000.00");
        assertThat(figures.result().amount().toPlainString()).isEqualTo("930000.00");
        assertThat(figures.days()).isEqualByComparingTo("30");
        assertThat(figures.resultPerDay().toPlainString()).isEqualTo("31000.00");
        assertThat(figures.tcePerDay().toPlainString()).isEqualTo("71000.00");
        assertThat(figures.utilization().toPlainString()).isEqualTo("0.8000");
    }

    @Test
    void aDaysLineWinsOverTheDates() {
        VoyageFigures figures = VoyageResultService.figures(List.of(sum("REV_FREIGHT", "1000"), sum("DAYS_VOYAGE", "8")),
                KpiTestAccounts.BY_CODE, VOYAGE, 6500);

        assertThat(figures.days()).isEqualByComparingTo("8");
        assertThat(figures.resultPerDay().toPlainString()).isEqualTo("125.00");
    }

    @Test
    @DisplayName("INV-K1 일수가 0이면 일당 값은 null이다")
    void zeroDaysGiveNullPerDayValues() {
        VoyageView sameDay = new VoyageView(1, "EU2701A", 1, "9000001", 1, "KR-EU", null, null,
                LocalDate.parse("2027-01-06"), LocalDate.parse("2027-01-06"), VoyageStatus.SAILING);

        VoyageFigures figures = VoyageResultService.figures(List.of(sum("REV_FREIGHT", "1000")),
                KpiTestAccounts.BY_CODE, sameDay, 6500);

        assertThat(figures.days()).isEqualByComparingTo("0");
        assertThat(figures.resultPerDay()).isNull();
        assertThat(figures.tcePerDay()).isNull();
    }

    @Test
    void noLinesGiveZeroAmountsAndTheDaysOfTheDates() {
        VoyageFigures figures = VoyageResultService.figures(List.of(), KpiTestAccounts.BY_CODE, VOYAGE, 6500);

        assertThat(figures.result().amount().toPlainString()).isEqualTo("0.00");
        assertThat(figures.days()).isEqualByComparingTo("30");
        assertThat(figures.resultPerDay().toPlainString()).isEqualTo("0.00");
        assertThat(figures.utilization().toPlainString()).isEqualTo("0.0000");
    }

    private static AccountSum sum(String accountCode, String value) {
        return new AccountSum(accountCode, new BigDecimal(value), List.of());
    }
}
