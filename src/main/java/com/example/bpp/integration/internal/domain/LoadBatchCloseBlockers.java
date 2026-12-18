package com.example.bpp.integration.internal.domain;

import com.example.bpp.integration.internal.persistence.LoadBatchRepository;
import com.example.bpp.performance.BlockingLoad;
import com.example.bpp.performance.CloseBlockingLoads;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The {@code integration} side of the INV-C4 port ({@code docs/05-integration-batch.md} section 5): the
 * load batches still running, and those that failed reconciliation with no later applied load of the
 * same source and feed. Joins the caller's transaction.
 */
@Component
class LoadBatchCloseBlockers implements CloseBlockingLoads {

    private final LoadBatchRepository batches;

    LoadBatchCloseBlockers(LoadBatchRepository batches) {
        this.batches = batches;
    }

    @Override
    public List<BlockingLoad> find() {
        return batches.findBlockingClose().stream()
                .map(batch -> new BlockingLoad(batch.id(), batch.source().name(), batch.feed().name(),
                        batch.status().name()))
                .toList();
    }
}
