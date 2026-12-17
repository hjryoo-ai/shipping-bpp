package com.example.bpp.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.shared.IngestOutcome.Applied;
import com.example.bpp.shared.IngestOutcome.Rejected;
import com.example.bpp.shared.IngestOutcome.Skipped;
import com.example.bpp.shared.LineValue.Amount;
import com.example.bpp.shared.LineValue.Quantity;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class LineValueTests {

    @Test
    void aQuantityHasNoCurrency() {
        LineValue value = new Quantity(new BigDecimal("5900"));

        assertThat(LineValue.currencyOf(value)).isNull();
        assertThat(value.number()).isEqualByComparingTo("5900");
    }

    @Test
    void anAmountExposesItsMoney() {
        LineValue value = new Amount(Money.of("440000", "EUR"));

        assertThat(LineValue.currencyOf(value)).isEqualTo("EUR");
        assertThat(value.number().toPlainString()).isEqualTo("440000.00");
    }

    @Test
    void ingestOutcomesAreAClosedSet() {
        assertThat(describe(new Applied(true))).isEqualTo("inserted");
        assertThat(describe(new Applied(false))).isEqualTo("updated");
        assertThat(describe(new Skipped())).isEqualTo("skipped");
        assertThat(describe(new Rejected(RejectReason.PERIOD_CLOSED, "2027-01 is closed"))).isEqualTo("PERIOD_CLOSED");
    }

    private static String describe(IngestOutcome outcome) {
        return switch (outcome) {
            case Applied(boolean inserted) -> inserted ? "inserted" : "updated";
            case Skipped _ -> "skipped";
            case Rejected(RejectReason reason, String _) -> reason.name();
        };
    }
}
