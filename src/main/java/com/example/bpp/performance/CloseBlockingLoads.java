package com.example.bpp.performance;

import java.util.List;

/**
 * Port for INV-C4: the load batches that keep any month from being closed. {@code performance} does not
 * know the {@code integration} module, so {@code integration} implements this port
 * ({@code docs/05-integration-batch.md} section 5, "적재 배치 포트").
 *
 * <p>An implementation joins the caller's transaction, so the month-end close sees the batches as they
 * are committed when it checks again after its {@code CLOSING} row is committed.
 */
public interface CloseBlockingLoads {

    /**
     * Batches still in progress ({@code RECEIVING}, {@code STAGED}), and batches {@code RECON_FAILED}
     * without a later ({@code id} greater) {@code APPLIED} batch of the same source and feed. Ordered by id;
     * empty when nothing blocks a close.
     */
    List<BlockingLoad> find();
}
