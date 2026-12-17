package com.example.bpp.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MoneyTests {

    private static final BigDecimal KRW_RATE = new BigDecimal("0.0007");

    @Test
    void normalizesToTheDefaultFractionDigitsOfTheCurrency() {
        assertThat(Money.of("12.345", "USD").amount().toPlainString()).isEqualTo("12.35");
        assertThat(Money.of("12", "USD").amount().toPlainString()).isEqualTo("12.00");
        assertThat(Money.of("1000007.5", "KRW").amount().toPlainString()).isEqualTo("1000008");
        assertThat(Money.of("440000.4", "EUR").amount().toPlainString()).isEqualTo("440000.40");
    }

    @Test
    void roundsNegativeAmountsHalfUpAwayFromZero() {
        assertThat(Money.of("-2.625", "USD").amount().toPlainString()).isEqualTo("-2.63");
        assertThat(Money.of("-2.624", "USD").amount().toPlainString()).isEqualTo("-2.62");
    }

    @Test
    void valuesWithTheSameAmountAndCurrencyAreEqual() {
        assertThat(Money.of("5", "USD")).isEqualTo(Money.of("5.000", "USD"));
    }

    @Test
    void addsAndSubtractsWithinOneCurrency() {
        Money total = Money.of("100.10", "USD").plus(Money.of("0.95", "USD")).minus(Money.of("1.05", "USD"));

        assertThat(total).isEqualTo(Money.of("100.00", "USD"));
        assertThat(total.negate().amount().toPlainString()).isEqualTo("-100.00");
    }

    @Test
    void rejectsArithmeticAcrossCurrencies() {
        assertThatThrownBy(() -> Money.of("1", "USD").plus(Money.of("1", "EUR")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("USD")
                .hasMessageContaining("EUR");
        assertThatThrownBy(() -> Money.of("1", "USD").minus(Money.of("1", "KRW")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sumsAnEmptyCollectionToZero() {
        assertThat(Money.sum(Money.USD, List.of()).amount().toPlainString()).isEqualTo("0.00");
    }

    @Test
    @DisplayName("Line-by-line USD conversion: three lines of 1,000,007 KRW at 0.0007 give 2100.00, not 2100.01")
    void convertsEachLineBeforeSumming() {
        List<Money> lines = List.of(
                Money.of("1000007", "KRW"), Money.of("1000007", "KRW"), Money.of("1000007", "KRW"));

        Money lineByLine = Money.sum(Money.USD, lines.stream().map(line -> line.toUsd(KRW_RATE)).toList());
        Money sumThenConvert = Money.sum(Currency.getInstance("KRW"), lines).toUsd(KRW_RATE);

        assertThat(lines.getFirst().toUsd(KRW_RATE).amount().toPlainString()).isEqualTo("700.00");
        assertThat(lineByLine.amount().toPlainString()).isEqualTo("2100.00");
        assertThat(lineByLine.currency()).isEqualTo(Money.USD);
        assertThat(sumThenConvert.amount().toPlainString()).isEqualTo("2100.01");
    }

    @Test
    void convertsToTwoDecimalsHalfUp() {
        assertThat(Money.of("340000123", "KRW").toUsd(KRW_RATE).amount().toPlainString()).isEqualTo("238000.09");
        assertThat(Money.of("339999877", "KRW").toUsd(KRW_RATE).amount().toPlainString()).isEqualTo("237999.91");
        assertThat(Money.of("-15", "EUR").toUsd(new BigDecimal("0.175")).amount().toPlainString()).isEqualTo("-2.63");
    }

    @Test
    void leavesUsdUnconverted() {
        Money usd = Money.of("9600000.00", "USD");

        assertThat(usd.toUsd(new BigDecimal("2"))).isSameAs(usd);
    }

    @Test
    void rejectsANonPositiveRate() {
        assertThatThrownBy(() -> Money.of("1", "EUR").toUsd(BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsCurrenciesWithoutFractionDigits() {
        assertThatThrownBy(() -> Money.of("1", "XAU")).isInstanceOf(IllegalArgumentException.class);
    }
}
