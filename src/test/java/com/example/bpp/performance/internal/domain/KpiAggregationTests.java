package com.example.bpp.performance.internal.domain;

import static com.example.bpp.performance.internal.domain.KpiTestAccounts.account;
import static com.example.bpp.performance.internal.domain.KpiTestAccounts.value;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.shared.Period;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KpiAggregationTests {

    private static final Period JAN = Period.of(2027, 1);
    private static final Period FEB = Period.of(2027, 2);

    private static final List<VarianceLine> LINES = List.of(
            line(JAN, 1, "KR-EU", "VOL_CEU", "12000", "11400"),
            line(JAN, 1, "KR-EU", "CAP_CEU", "15000", "15000"),
            line(JAN, 2, "KR-NA", "VOL_CEU", "8000", "8400"),
            line(JAN, 2, "KR-NA", "CAP_CEU", "10000", "10000"),
            line(FEB, 2, "KR-NA", "VOL_CEU", "100", "0"));

    @Test
    void groupsPerMonthAndTradeInLineOrder() {
        List<KpiLine> kpis = KpiAggregation.perTrade(LINES);

        assertThat(kpis).hasSize(18);
        assertThat(kpis).extracting(line -> line.period() + " " + line.tradeCode() + " " + line.code())
                .startsWith("2027-01 KR-EU UTILIZATION", "2027-01 KR-EU NET_FREIGHT_PER_CEU")
                .contains("2027-01 KR-NA UTILIZATION", "2027-02 KR-NA BUNKER_COST_PER_CEU");
        assertThat(kpis.get(0).tradeId()).isEqualTo(1L);
        assertThat(kpis.get(0).planValue().toPlainString()).isEqualTo("0.8000");
        assertThat(kpis.get(0).actualValue().toPlainString()).isEqualTo("0.7600");
        assertThat(kpis.get(6).tradeCode()).isEqualTo("KR-NA");
        assertThat(kpis.get(6).actualValue().toPlainString()).isEqualTo("0.8400");
    }

    @Test
    @DisplayName("INV-K2 전체 범위는 월마다 모든 항로의 계정 합계로 계산하고 항로가 없다")
    void allTradesGroupsPerMonthOnly() {
        List<KpiLine> kpis = KpiAggregation.allTrades(LINES);

        assertThat(kpis).hasSize(12);
        assertThat(kpis).allSatisfy(line -> {
            assertThat(line.tradeId()).isNull();
            assertThat(line.tradeCode()).isNull();
        });
        assertThat(kpis.getFirst().actualValue().toPlainString()).isEqualTo("0.7920");
        // February has no CAP_CEU: UTILIZATION is undefined on both sides (INV-K1).
        assertThat(kpis.get(6).period()).isEqualTo(FEB);
        assertThat(kpis.get(6).planValue()).isNull();
        assertThat(kpis.get(6).actualValue()).isNull();
    }

    @Test
    void noLinesGiveNoKpis() {
        assertThat(KpiAggregation.perTrade(List.of())).isEmpty();
        assertThat(KpiAggregation.allTrades(List.of())).isEmpty();
    }

    private static VarianceLine line(Period period, long tradeId, String tradeCode, String accountCode, String plan,
            String actual) {
        return new VarianceLine(period, tradeId, tradeCode, account(accountCode), value(accountCode, plan),
                value(accountCode, actual), value(accountCode, "0"), null);
    }
}
