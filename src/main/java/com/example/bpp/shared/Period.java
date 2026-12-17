package com.example.bpp.shared;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A calendar month. Written as {@code yyyy-MM} in the API and stored as the first day of the month.
 *
 * <p>JSON and request-parameter conversion live in the {@code platform} module, not here.
 */
public record Period(YearMonth value) implements Comparable<Period> {

    private static final Pattern FORMAT = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    public Period {
        Objects.requireNonNull(value, "value");
        if (value.getYear() < 1 || value.getYear() > 9999) {
            throw new IllegalArgumentException("Year out of range: " + value.getYear());
        }
    }

    public static Period of(int year, int month) {
        return new Period(YearMonth.of(year, month));
    }

    public static Period of(YearMonth value) {
        return new Period(value);
    }

    /** Parses {@code yyyy-MM}. Anything else throws {@link IllegalArgumentException}. */
    public static Period parse(CharSequence text) {
        Objects.requireNonNull(text, "text");
        if (!FORMAT.matcher(text).matches()) {
            throw new IllegalArgumentException("Period must be yyyy-MM: " + text);
        }
        return new Period(YearMonth.parse(text));
    }

    /** The period stored as {@code date}. The date must be the first day of a month. */
    public static Period ofFirstDay(LocalDate firstDay) {
        Objects.requireNonNull(firstDay, "firstDay");
        if (firstDay.getDayOfMonth() != 1) {
            throw new IllegalArgumentException("Not the first day of a month: " + firstDay);
        }
        return new Period(YearMonth.from(firstDay));
    }

    /** The month that contains {@code date}. */
    public static Period containing(LocalDate date) {
        return new Period(YearMonth.from(date));
    }

    public int year() {
        return value.getYear();
    }

    public int month() {
        return value.getMonthValue();
    }

    public LocalDate firstDay() {
        return value.atDay(1);
    }

    public LocalDate lastDay() {
        return value.atEndOfMonth();
    }

    public int lengthOfMonth() {
        return value.lengthOfMonth();
    }

    public Period plusMonths(long months) {
        return new Period(value.plusMonths(months));
    }

    public Period next() {
        return plusMonths(1);
    }

    public Period previous() {
        return plusMonths(-1);
    }

    public boolean isBefore(Period other) {
        return value.isBefore(other.value);
    }

    public boolean isAfter(Period other) {
        return value.isAfter(other.value);
    }

    @Override
    public int compareTo(Period other) {
        return value.compareTo(other.value);
    }

    /** {@code yyyy-MM}. */
    @Override
    public String toString() {
        return value.toString();
    }
}
