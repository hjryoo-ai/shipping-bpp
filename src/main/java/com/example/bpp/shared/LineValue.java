package com.example.bpp.shared;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * The value of one plan, actual or estimate line. An account whose unit is {@code MONEY} has an
 * {@link Amount}; {@code CEU} and {@code DAY} accounts have a {@link Quantity} (INV-P4, INV-A4).
 */
public sealed interface LineValue {

    BigDecimal number();

    record Quantity(BigDecimal number) implements LineValue {

        public Quantity {
            Objects.requireNonNull(number, "number");
        }
    }

    record Amount(Money money) implements LineValue {

        public Amount {
            Objects.requireNonNull(money, "money");
        }

        @Override
        public BigDecimal number() {
            return money.amount();
        }
    }

    /** The currency code to store in the {@code currency} column; {@code null} for a quantity. */
    static String currencyOf(LineValue value) {
        return switch (value) {
            case Quantity _ -> null;
            case Amount(Money money) -> money.currency().getCurrencyCode();
        };
    }
}
