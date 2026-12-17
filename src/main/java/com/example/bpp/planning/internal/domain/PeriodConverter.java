package com.example.bpp.planning.internal.domain;

import com.example.bpp.shared.Period;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.time.LocalDate;

/** {@link Period} as the first day of the month in a {@code date} column. Applied with an explicit {@code @Convert}. */
@Converter
public class PeriodConverter implements AttributeConverter<Period, LocalDate> {

    @Override
    public LocalDate convertToDatabaseColumn(Period period) {
        return period == null ? null : period.firstDay();
    }

    @Override
    public Period convertToEntityAttribute(LocalDate firstDay) {
        return firstDay == null ? null : Period.ofFirstDay(firstDay);
    }
}
