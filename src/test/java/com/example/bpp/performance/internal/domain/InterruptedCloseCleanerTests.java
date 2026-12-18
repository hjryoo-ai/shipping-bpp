package com.example.bpp.performance.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.performance.CloseTestData;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** At startup, months left {@code CLOSING} by a previous process are reopened; closed months stay closed. */
@IntegrationTest
class InterruptedCloseCleanerTests {

    @Autowired
    InterruptedCloseCleaner cleaner;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    PlanVersions planVersions;

    @Test
    @DisplayName("INV-C6 시작할 때 CLOSING으로 남은 period_close 줄을 지워 그 달을 다시 연다")
    void reopensTheMonthsAPreviousProcessLeftClosing() {
        CloseTestData data = new CloseTestData(jdbc, dataSource, planVersions);
        long version = data.goldenConfirmed();
        data.closeRow("2026-11", "CLOSED", version, null);
        data.closeRow("2026-12", "CLOSING", version, data.runningCloseJob());
        data.closeRow("2027-01", "CLOSING", version, null);

        assertThat(cleaner.reopenInterruptedCloses()).containsExactly(Period.of(2026, 12), Period.of(2027, 1));

        assertThat(jdbc.sql("select to_char(period, 'YYYY-MM') || ' ' || status from period_close")
                .query(String.class).list()).containsExactly("2026-11 CLOSED");
        assertThat(cleaner.reopenInterruptedCloses()).isEmpty();
    }
}
