package com.example.bpp.integration.internal.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * One load batch while its Spring Batch job runs. The {@code stage} step leaves the exact staging
 * figures here for the {@code reconcile} step: the stored totals are rounded to {@code numeric(19,4)}.
 */
final class BatchRun {

    private final long loadBatchId;
    private final SourceSystem source;
    private final Feed feed;
    private final FeedPage page;
    private final Instant startedAt;
    private volatile StagingResult staging;

    BatchRun(long loadBatchId, SourceSystem source, Feed feed, FeedPage page, Instant startedAt) {
        this.loadBatchId = loadBatchId;
        this.source = Objects.requireNonNull(source, "source");
        this.feed = Objects.requireNonNull(feed, "feed");
        this.page = Objects.requireNonNull(page, "page");
        this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
    }

    long loadBatchId() {
        return loadBatchId;
    }

    SourceSystem source() {
        return source;
    }

    Feed feed() {
        return feed;
    }

    FeedPage page() {
        return page;
    }

    Instant startedAt() {
        return startedAt;
    }

    StagingResult staging() {
        StagingResult result = staging;
        if (result == null) {
            throw new IllegalStateException("Load batch " + loadBatchId + " has not been staged");
        }
        return result;
    }

    void staged(StagingResult result) {
        this.staging = Objects.requireNonNull(result, "result");
    }
}
