package com.example.bpp.platform.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.platform.AuditLog;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.TestClock;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class AuditLogTests {

    @Autowired
    AuditLog auditLog;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;

    @Test
    void recordsAnEntryWithTheClockTime() {
        auditLog.record("alice", "PLAN_VERSION_CONFIRMED", "plan_version", "1", Map.of("code", "FY2027-BUDGET-V1"));

        Map<String, Object> row = jdbc.sql("""
                        select actor, action, entity_type, entity_id, detail::text as detail, occurred_at from audit_log
                        """)
                .query()
                .singleRow();
        assertThat(row).containsEntry("actor", "alice")
                .containsEntry("action", "PLAN_VERSION_CONFIRMED")
                .containsEntry("entity_type", "plan_version")
                .containsEntry("entity_id", "1");
        assertThat((String) row.get("detail")).isEqualTo("{\"code\": \"FY2027-BUDGET-V1\"}");
        assertThat(jdbc.sql("select occurred_at from audit_log").query(OffsetDateTime.class).single().toInstant())
                .isEqualTo(TestClock.DEFAULT_INSTANT);
    }

    @Test
    void rollsBackWithTheCallersTransaction() {
        transactions.executeWithoutResult(tx -> {
            auditLog.record("alice", "PERIOD_CLOSED", "period_close", "2027-01", Map.of());
            tx.setRollbackOnly();
        });

        assertThat(jdbc.sql("select count(*) from audit_log").query(Long.class).single()).isZero();
    }
}
