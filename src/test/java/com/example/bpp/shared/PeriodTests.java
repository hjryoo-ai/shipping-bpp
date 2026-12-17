package com.example.bpp.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PeriodTests {

    @Test
    void parsesAndPrintsYearMonth() {
        Period period = Period.parse("2027-01");

        assertThat(period.year()).isEqualTo(2027);
        assertThat(period.month()).isEqualTo(1);
        assertThat(period).hasToString("2027-01");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-1", "2027-13", "2027-00", "27-01", "2027-01-01", "2027/01", " 2027-01", ""})
    void rejectsAnythingButYyyyMm(String text) {
        assertThatThrownBy(() -> Period.parse(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mapsToAndFromTheFirstDayOfTheMonth() {
        Period period = Period.of(2027, 2);

        assertThat(period.firstDay()).isEqualTo(LocalDate.of(2027, 2, 1));
        assertThat(period.lastDay()).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(period.lengthOfMonth()).isEqualTo(28);
        assertThat(Period.ofFirstDay(LocalDate.of(2027, 2, 1))).isEqualTo(period);
        assertThat(Period.containing(LocalDate.of(2027, 2, 17))).isEqualTo(period);
    }

    @Test
    void rejectsADateThatIsNotTheFirstDay() {
        assertThatThrownBy(() -> Period.ofFirstDay(LocalDate.of(2027, 2, 2)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void movesAcrossYearBoundaries() {
        assertThat(Period.of(2027, 1).previous()).isEqualTo(Period.of(2026, 12));
        assertThat(Period.of(2026, 12).next()).isEqualTo(Period.of(2027, 1));
        assertThat(Period.of(2027, 1).plusMonths(11)).isEqualTo(Period.of(2027, 12));
    }

    @Test
    void ordersChronologically() {
        assertThat(Period.of(2026, 12)).isLessThan(Period.of(2027, 1));
        assertThat(Period.of(2027, 1).isBefore(Period.of(2027, 2))).isTrue();
        assertThat(Period.of(2027, 2).isAfter(Period.of(2027, 1))).isTrue();
    }
}
