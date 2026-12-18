package com.example.bpp.performance.internal.domain;

import static com.example.bpp.performance.internal.domain.KpiTestAccounts.total;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link KpiCalculator} without Spring. Expected values are the golden KPIs of {@code docs/06-testing.md} section 3. */
class KpiCalculatorTests {

    /** KR-EU plan, golden data, USD. */
    static final List<AccountTotal> EU_PLAN = List.of(
            total("VOL_CEU", "12000"), total("CAP_CEU", "15000"), total("DAYS_VOYAGE", "120"),
            total("REV_FREIGHT", "9600000"), total("COST_BUNKER", "2100000"), total("COST_PORT", "440000"),
            total("COST_CANAL", "500000"), total("COST_CARGO", "490000"), total("COST_CHARTER", "2400000"));

    static final List<AccountTotal> EU_ACTUAL = List.of(
            total("VOL_CEU", "11400"), total("CAP_CEU", "15000"), total("DAYS_VOYAGE", "124"),
            total("REV_FREIGHT", "9348000"), total("COST_BUNKER", "2250000"), total("COST_PORT", "451000"),
            total("COST_CANAL", "500000"), total("COST_CARGO", "476000"), total("COST_CHARTER", "2400000"));

    /** KR-NA plan has no COST_CANAL line. */
    static final List<AccountTotal> NA_PLAN = List.of(
            total("VOL_CEU", "8000"), total("CAP_CEU", "10000"), total("DAYS_VOYAGE", "90"),
            total("REV_FREIGHT", "7200000"), total("COST_BUNKER", "1500000"), total("COST_PORT", "300000"),
            total("COST_CHARTER", "1800000"));

    static final List<AccountTotal> NA_ACTUAL = List.of(
            total("VOL_CEU", "8400"), total("CAP_CEU", "10000"), total("DAYS_VOYAGE", "88"),
            total("REV_FREIGHT", "7476000"), total("COST_BUNKER", "1560000"), total("COST_PORT", "310000"),
            total("COST_CANAL", "120000"), total("COST_CHARTER", "1800000"));

    @Test
    void calculatesTheGoldenKpisOfEachTrade() {
        assertThat(strings(KpiCalculator.calculate(EU_PLAN)))
                .containsExactly("0.8000", "800.00", "3670000.00", "30583.33", "50583.33", "175.00");
        assertThat(strings(KpiCalculator.calculate(EU_ACTUAL)))
                .containsExactly("0.7600", "820.00", "3271000.00", "26379.03", "45733.87", "197.37");
        assertThat(strings(KpiCalculator.calculate(NA_PLAN)))
                .containsExactly("0.8000", "900.00", "3600000.00", "40000.00", "60000.00", "187.50");
        assertThat(strings(KpiCalculator.calculate(NA_ACTUAL)))
                .containsExactly("0.8400", "890.00", "3686000.00", "41886.36", "62340.91", "185.71");
    }

    @Test
    void returnsTheSixKpisInContractOrder() {
        assertThat(KpiCalculator.calculate(EU_PLAN)).extracting(KpiValue::code).containsExactly(
                KpiCode.UTILIZATION, KpiCode.NET_FREIGHT_PER_CEU, KpiCode.OPERATING_RESULT,
                KpiCode.RESULT_PER_DAY, KpiCode.TCE_PER_DAY, KpiCode.BUNKER_COST_PER_CEU);
    }

    @Test
    @DisplayName("INV-K2 전체 범위의 지표는 두 항로의 계정 합계로 다시 계산한다")
    void allTradesAreRecalculatedFromAccountTotals() {
        List<AccountTotal> plan = new ArrayList<>(EU_PLAN);
        plan.addAll(NA_PLAN);
        List<AccountTotal> actual = new ArrayList<>(EU_ACTUAL);
        actual.addAll(NA_ACTUAL);

        assertThat(strings(KpiCalculator.calculate(plan)))
                .containsExactly("0.8000", "840.00", "7270000.00", "34619.05", "54619.05", "180.00");
        assertThat(strings(KpiCalculator.calculate(actual)))
                .containsExactly("0.7920", "849.70", "6957000.00", "32816.04", "52627.36", "192.42");
    }

    @Test
    @DisplayName("INV-K2 전체 지표는 항로별 지표의 평균이 아니다")
    void allTradesIsNotTheAverageOfTradeRatios() {
        List<AccountTotal> actual = new ArrayList<>(EU_ACTUAL);
        actual.addAll(NA_ACTUAL);
        // KR-EU 0.7600 and KR-NA 0.8400 average to 0.8000; the account totals give 19800 / 25000.
        BigDecimal average = new BigDecimal("0.7600").add(new BigDecimal("0.8400")).divide(new BigDecimal("2"));

        BigDecimal utilization = KpiCalculator.calculate(actual).getFirst().value();

        assertThat(utilization.toPlainString()).isEqualTo("0.7920");
        assertThat(utilization).isNotEqualByComparingTo(average);
    }

    @Test
    @DisplayName("INV-K1 CAP_CEU가 0이면 UTILIZATION은 null이다")
    void zeroCapacityGivesNullUtilization() {
        List<KpiValue> kpis = KpiCalculator.calculate(List.of(total("CAP_CEU", "0"), total("VOL_CEU", "100")));

        assertThat(kpis.getFirst().code()).isEqualTo(KpiCode.UTILIZATION);
        assertThat(kpis.getFirst().value()).isNull();
    }

    @Test
    @DisplayName("INV-K1 분모 계정이 없으면 그 지표는 null이고 예외가 없다")
    void missingDenominatorsGiveNullWithoutException() {
        List<KpiValue> kpis = KpiCalculator.calculate(List.of(total("REV_FREIGHT", "1000"), total("COST_BUNKER", "300")));

        assertThat(kpis).extracting(KpiValue::code, KpiValue::value).containsExactly(
                org.assertj.core.groups.Tuple.tuple(KpiCode.UTILIZATION, null),
                org.assertj.core.groups.Tuple.tuple(KpiCode.NET_FREIGHT_PER_CEU, null),
                org.assertj.core.groups.Tuple.tuple(KpiCode.OPERATING_RESULT, new BigDecimal("700.00")),
                org.assertj.core.groups.Tuple.tuple(KpiCode.RESULT_PER_DAY, null),
                org.assertj.core.groups.Tuple.tuple(KpiCode.TCE_PER_DAY, null),
                org.assertj.core.groups.Tuple.tuple(KpiCode.BUNKER_COST_PER_CEU, null));
    }

    @Test
    @DisplayName("INV-K1 계정이 하나도 없으면 비율은 모두 null, 영업 결과는 0.00이다")
    void noAccountsGiveNullRatiosAndZeroResult() {
        assertThat(strings(KpiCalculator.calculate(List.of())))
                .containsExactly(null, null, "0.00", null, null, null);
    }

    @Test
    void aMissingNumeratorAccountCountsAsZero() {
        List<KpiValue> kpis = KpiCalculator.calculate(List.of(total("VOL_CEU", "100"), total("CAP_CEU", "200")));

        assertThat(strings(kpis)).containsExactly("0.5000", "0.00", "0.00", null, null, "0.00");
    }

    @Test
    void sumsSeveralTotalsOfTheSameAccount() {
        List<KpiValue> kpis = KpiCalculator.calculate(List.of(
                total("VOL_CEU", "5900"), total("VOL_CEU", "5500"), total("CAP_CEU", "15000")));

        assertThat(kpis.getFirst().value().toPlainString()).isEqualTo("0.7600");
    }

    @Test
    void otherRevenueCountsAsRevenueButNotAsFreight() {
        List<KpiValue> kpis = KpiCalculator.calculate(List.of(
                total("VOL_CEU", "10"), total("DAYS_VOYAGE", "2"), total("REV_FREIGHT", "100"),
                total("REV_OTHER", "50"), total("COST_CHARTER", "30"), total("COST_PORT", "20")));

        // NET_FREIGHT_PER_CEU 100 / 10; OPERATING_RESULT 150 - 50; TCE (150 - 20) / 2.
        assertThat(strings(kpis)).containsExactly(null, "10.00", "100.00", "50.00", "65.00", "0.00");
    }

    @Test
    void roundsEachDivisionOnceHalfUp() {
        // 2 / 3 = 0.66666… is 0.6667 at 4 decimals; 1 / 8 = 0.125 is 0.13 at 2 decimals.
        assertThat(KpiCalculator.calculate(List.of(total("VOL_CEU", "2"), total("CAP_CEU", "3"))).getFirst()
                .value().toPlainString()).isEqualTo("0.6667");
        assertThat(KpiCalculator.calculate(List.of(total("VOL_CEU", "8"), total("REV_FREIGHT", "1"))).get(1)
                .value().toPlainString()).isEqualTo("0.13");
        // A negative result rounds away from zero: -2.625 per day is -2.63.
        assertThat(KpiCalculator.calculate(List.of(total("DAYS_VOYAGE", "8"), total("COST_PORT", "21"))).get(3)
                .value().toPlainString()).isEqualTo("-2.63");
    }

    @Test
    void refusesAnAmountThatIsNotUsd() {
        assertThatThrownBy(() -> new AccountTotal(KpiTestAccounts.account("COST_PORT"),
                new LineValue.Amount(Money.of("100", "EUR"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountTotal(KpiTestAccounts.account("VOL_CEU"),
                new LineValue.Amount(Money.usd("100"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static List<String> strings(List<KpiValue> kpis) {
        return kpis.stream().map(kpi -> kpi.value() == null ? null : kpi.value().toPlainString()).toList();
    }
}
