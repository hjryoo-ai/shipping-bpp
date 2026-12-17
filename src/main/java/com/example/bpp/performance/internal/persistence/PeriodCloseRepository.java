package com.example.bpp.performance.internal.persistence;

import com.example.bpp.shared.Period;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for the {@code period_close} table. Joins the caller's transaction. */
@Repository
public class PeriodCloseRepository {

    private final JdbcClient jdbc;

    PeriodCloseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Those of {@code periods} that are {@code CLOSING} or {@code CLOSED}, in month order. A month without a row is open. */
    public List<Period> findNotOpen(Collection<Period> periods) {
        if (periods.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select period from period_close where period in (:periods) order by period")
                .param("periods", periods.stream().map(Period::firstDay).toList())
                .query(LocalDate.class)
                .list()
                .stream()
                .map(Period::ofFirstDay)
                .toList();
    }
}
