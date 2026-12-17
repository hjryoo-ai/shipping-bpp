package com.example.bpp.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * An amount in one currency.
 *
 * <p>The amount is normalized on creation to the currency's default fraction digits with
 * {@link RoundingMode#HALF_UP} (KRW 0, USD 2). Adding or subtracting values of different currencies
 * throws {@link IllegalArgumentException}. Conversion to USD is done per line with
 * {@link #toUsd(BigDecimal)}; sum the converted lines, never convert a sum.
 */
public record Money(BigDecimal amount, Currency currency) {

    public static final Currency USD = Currency.getInstance("USD");

    /** Scale of a USD amount produced by {@link #toUsd(BigDecimal)}. */
    public static final int USD_SCALE = 2;

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        int digits = currency.getDefaultFractionDigits();
        if (digits < 0) {
            throw new IllegalArgumentException(
                    "Currency " + currency.getCurrencyCode() + " has no default fraction digits");
        }
        amount = amount.setScale(digits, RoundingMode.HALF_UP);
    }

    public static Money of(String amount, String currencyCode) {
        return new Money(new BigDecimal(amount), Currency.getInstance(currencyCode));
    }

    public static Money of(BigDecimal amount, String currencyCode) {
        return new Money(amount, Currency.getInstance(currencyCode));
    }

    public static Money usd(BigDecimal amount) {
        return new Money(amount, USD);
    }

    public static Money usd(String amount) {
        return new Money(new BigDecimal(amount), USD);
    }

    public static Money zero(Currency currency) {
        return new Money(BigDecimal.ZERO, currency);
    }

    /** Sums values that must all be in {@code currency}. An empty collection gives zero. */
    public static Money sum(Currency currency, Iterable<Money> values) {
        Money total = zero(currency);
        for (Money value : values) {
            total = total.plus(value);
        }
        return total;
    }

    public String currencyCode() {
        return currency.getCurrencyCode();
    }

    public boolean isUsd() {
        return USD.equals(currency);
    }

    public int signum() {
        return amount.signum();
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    public Money negate() {
        return new Money(amount.negate(), currency);
    }

    /**
     * Converts this single line to USD: {@code amount × rateToUsd}, rounded to 2 decimals
     * {@code HALF_UP}. A USD amount is returned unchanged and the rate is not used.
     */
    public Money toUsd(BigDecimal rateToUsd) {
        if (isUsd()) {
            return this;
        }
        Objects.requireNonNull(rateToUsd, "rateToUsd");
        if (rateToUsd.signum() <= 0) {
            throw new IllegalArgumentException("rateToUsd must be positive: " + rateToUsd.toPlainString());
        }
        return new Money(amount.multiply(rateToUsd).setScale(USD_SCALE, RoundingMode.HALF_UP), USD);
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(
                    "Currency mismatch: " + currency.getCurrencyCode() + " and " + other.currency.getCurrencyCode());
        }
    }

    @Override
    public String toString() {
        return amount.toPlainString() + " " + currency.getCurrencyCode();
    }
}
