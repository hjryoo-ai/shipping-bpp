package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.performance.BlockingLoad;
import com.example.bpp.performance.CloseBlockingLoads;
import com.example.bpp.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The {@code integration} implementation of the INV-C4 port. */
@IntegrationTest
class LoadBatchCloseBlockersTests {

    @Autowired
    CloseBlockingLoads port;

    @Autowired
    JdbcClient jdbc;

    @Test
    void theImplementationIsTheIntegrationOne() {
        assertThat(port).isInstanceOf(LoadBatchCloseBlockers.class);
    }

    @Test
    void nothingBlocksWithoutBatches() {
        assertThat(port.find()).isEmpty();
    }

    @Test
    @DisplayName("INV-C4 진행 중인 배치와, 뒤에 같은 원천·피드의 APPLIED가 없는 RECON_FAILED 배치를 배치 ID 순으로 돌려준다")
    void reportsRunningBatchesAndUnresolvedReconciliationFailures() {
        long receiving = insert("OPS", "VOYAGES", "RECEIVING");
        long staged = insert("CARGO", "ACTUALS", "STAGED");
        insert("FINANCE", "ACTUALS", "RECON_FAILED");
        insert("FINANCE", "ACTUALS", "APPLIED");
        insert("CARGO", "VOYAGES", "APPLIED");
        long reconAfterApplied = insert("CARGO", "VOYAGES", "RECON_FAILED");
        long reconOtherFeedApplied = insert("OPS", "ACTUALS", "RECON_FAILED");
        insert("OPS", "FX_RATES", "APPLIED");
        insert("MARKET", "FX_RATES", "FAILED");

        assertThat(port.find()).containsExactly(
                new BlockingLoad(receiving, "OPS", "VOYAGES", "RECEIVING"),
                new BlockingLoad(staged, "CARGO", "ACTUALS", "STAGED"),
                new BlockingLoad(reconAfterApplied, "CARGO", "VOYAGES", "RECON_FAILED"),
                new BlockingLoad(reconOtherFeedApplied, "OPS", "ACTUALS", "RECON_FAILED"));
        assertThat(port.find()).extracting(BlockingLoad::inProgress).containsExactly(true, true, false, false);
    }

    @Test
    void aLaterFailedLoadDoesNotClearAReconciliationFailure() {
        long recon = insert("CARGO", "ACTUALS", "RECON_FAILED");
        insert("CARGO", "ACTUALS", "FAILED");

        assertThat(port.find()).extracting(BlockingLoad::loadBatchId).containsExactly(recon);
    }

    private long insert(String source, String feed, String status) {
        return jdbc.sql("""
                        insert into load_batch (source_system, feed, status) values (:source, :feed, :status)
                        returning id
                        """)
                .param("source", source)
                .param("feed", feed)
                .param("status", status)
                .query(Long.class)
                .single();
    }
}
