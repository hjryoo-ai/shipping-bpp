package com.example.bpp.platform.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.platform.Savepoints;
import com.example.bpp.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class SavepointsTests {

    @Autowired
    Savepoints savepoints;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aFailedStatementInASavepointLeavesTheCallersTransactionUsable() {
        transactions.executeWithoutResult(status -> {
            insertPort("KRPTK");
            assertThatThrownBy(() -> savepoints.run(() -> {
                insertPort("DEBRV");
                return insertPort("KRPTK"); // uq_port_unlocode
            })).isInstanceOf(DataIntegrityViolationException.class);
            insertPort("USBAL");
            assertThat(status.isRollbackOnly()).isFalse();
        });

        assertThat(unlocodes()).containsExactly("KRPTK", "USBAL");
    }

    @Test
    void workThatSucceedsCommitsWithTheCaller() {
        transactions.executeWithoutResult(status -> {
            String result = savepoints.run(() -> {
                insertPort("DEBRV");
                return "done";
            });
            assertThat(result).isEqualTo("done");
        });

        assertThat(unlocodes()).containsExactly("DEBRV");
    }

    @Test
    void withoutATransactionTheWorkRunsInItsOwn() {
        assertThatThrownBy(() -> savepoints.run(() -> {
            insertPort("DEBRV");
            return insertPort("DEBRV");
        })).isInstanceOf(DataIntegrityViolationException.class);
        savepoints.run(() -> insertPort("KRPTK"));

        assertThat(unlocodes()).containsExactly("KRPTK");
    }

    private int insertPort(String unlocode) {
        return jdbc.sql("insert into port (unlocode, name) values (:unlocode, :unlocode)")
                .param("unlocode", unlocode)
                .update();
    }

    private List<String> unlocodes() {
        return jdbc.sql("select unlocode from port order by unlocode").query(String.class).list();
    }
}
