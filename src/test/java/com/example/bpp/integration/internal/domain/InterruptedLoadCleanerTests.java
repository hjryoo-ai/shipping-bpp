package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.TestClock;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** At startup, batches left {@code RECEIVING} or {@code STAGED} by a previous process become {@code FAILED}. */
@IntegrationTest
class InterruptedLoadCleanerTests {

    @Autowired
    InterruptedLoadCleaner cleaner;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestClock clock;

    @Autowired
    com.example.bpp.integration.internal.persistence.LoadBatchRepository batches;

    @Test
    void failsTheBatchesAPreviousProcessLeftUnfinished() {
        insert("OPS", "VOYAGES", "RECEIVING", null);
        insert("OPS", "ACTUALS", "STAGED", null);
        insert("CARGO", "ACTUALS", "APPLIED", "2027-02-01T00:00:00Z");
        insert("FINANCE", "ACTUALS", "RECON_FAILED", "2027-02-01T00:00:00Z");
        jdbc.sql("insert into feed_cursor (source_system, feed, cursor_value) values ('OPS', 'ACTUALS', 'c0')").update();
        clock.set(Instant.parse("2027-02-04T00:00:00Z"));

        assertThat(batches.existsWithStatusIn(java.util.List.of(LoadStatus.RECEIVING, LoadStatus.STAGED))).isTrue();

        assertThat(cleaner.failInterruptedBatches()).isEqualTo(2);

        assertThat(batches.existsWithStatusIn(java.util.List.of(LoadStatus.RECEIVING, LoadStatus.STAGED))).isFalse();
        assertThat(batches.existsWithStatusIn(java.util.List.of(LoadStatus.RECON_FAILED))).isTrue();

        assertThat(jdbc.sql("""
                        select status || ' ' || to_char(finished_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
                        from load_batch order by id
                        """).query(String.class).list())
                .containsExactly(
                        "FAILED 2027-02-04T00:00:00Z",
                        "FAILED 2027-02-04T00:00:00Z",
                        "APPLIED 2027-02-01T00:00:00Z",
                        "RECON_FAILED 2027-02-01T00:00:00Z");
        assertThat(jdbc.sql("select cursor_value from feed_cursor").query(String.class).single())
                .as("no cursor is saved (INV-L6)")
                .isEqualTo("c0");
        assertThat(cleaner.failInterruptedBatches()).isZero();
    }

    private void insert(String source, String feed, String status, String finishedAt) {
        jdbc.sql("""
                        insert into load_batch (source_system, feed, status, finished_at)
                        values (:source, :feed, :status, cast(:finishedAt as timestamptz))
                        """)
                .param("source", source)
                .param("feed", feed)
                .param("status", status)
                .param("finishedAt", finishedAt)
                .update();
    }
}
