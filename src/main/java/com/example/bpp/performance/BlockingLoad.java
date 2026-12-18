package com.example.bpp.performance;

import java.util.Objects;
import java.util.Set;

/**
 * A load batch that keeps a month from being closed (INV-C4), as {@link CloseBlockingLoads} reports it.
 *
 * @param sourceSystem the source name, for example {@code CARGO}
 * @param feed the feed name, for example {@code ACTUALS}
 * @param status {@code RECEIVING} or {@code STAGED} (still in progress), or {@code RECON_FAILED}
 *     (reconciliation failed and no later load of the same source and feed was applied)
 */
public record BlockingLoad(long loadBatchId, String sourceSystem, String feed, String status) {

    /** The statuses of a batch that has not finished. */
    public static final Set<String> IN_PROGRESS = Set.of("RECEIVING", "STAGED");

    /** The status of a batch whose reconciliation failed. */
    public static final String RECON_FAILED = "RECON_FAILED";

    public BlockingLoad {
        Objects.requireNonNull(sourceSystem, "sourceSystem");
        Objects.requireNonNull(feed, "feed");
        Objects.requireNonNull(status, "status");
        if (!IN_PROGRESS.contains(status) && !RECON_FAILED.equals(status)) {
            throw new IllegalArgumentException("Not a status that blocks a close: " + status);
        }
    }

    /** True for {@code RECEIVING} and {@code STAGED}. */
    public boolean inProgress() {
        return IN_PROGRESS.contains(status);
    }
}
