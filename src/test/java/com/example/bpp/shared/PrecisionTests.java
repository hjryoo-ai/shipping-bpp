package com.example.bpp.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrecisionTests {

    @Test
    @DisplayName("Negative rounding: -2.625 to 2 decimals is -2.63, as PostgreSQL round(numeric, 2)")
    void roundsNegativeValuesLikePostgres() {
        assertThat(Precision.PERCENT.round(new BigDecimal("-2.625")).toPlainString()).isEqualTo("-2.63");
        assertThat(Precision.PERCENT.round(new BigDecimal("2.625")).toPlainString()).isEqualTo("2.63");
    }

    @Test
    void dividesWithOneRoundingToTheScaleOfTheKind() {
        assertThat(Precision.RATIO.divide(new BigDecimal("11400"), new BigDecimal("15000")).orElseThrow().toPlainString())
                .isEqualTo("0.7600");
        assertThat(Precision.PER_UNIT.divide(new BigDecimal("3271000.00"), new BigDecimal("124")).orElseThrow().toPlainString())
                .isEqualTo("26379.03");
    }

    @Test
    @DisplayName("INV-K1 dividing by zero or by nothing is empty, not an exception")
    void dividingByZeroOrMissingIsEmpty() {
        assertThat(Precision.RATIO.divide(new BigDecimal("100"), BigDecimal.ZERO)).isEmpty();
        assertThat(Precision.RATIO.divide(new BigDecimal("100"), new BigDecimal("0.0000"))).isEmpty();
        assertThat(Precision.RATIO.divide(new BigDecimal("100"), null)).isEmpty();
        assertThat(Precision.RATIO.divide(null, BigDecimal.ONE)).isEmpty();
    }

    @Test
    void scalesMatchTheRoundingTable() {
        assertThat(Precision.USD_AMOUNT.scale()).isEqualTo(2);
        assertThat(Precision.QUANTITY_STORED.scale()).isEqualTo(4);
        assertThat(Precision.QUANTITY.scale()).isEqualTo(2);
        assertThat(Precision.RATIO.scale()).isEqualTo(4);
        assertThat(Precision.PER_UNIT.scale()).isEqualTo(2);
        assertThat(Precision.PERCENT.scale()).isEqualTo(2);
        assertThat(Precision.FX_RATE.scale()).isEqualTo(8);
    }
}
