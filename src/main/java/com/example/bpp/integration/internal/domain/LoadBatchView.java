package com.example.bpp.integration.internal.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One {@code load_batch} row. */
public record LoadBatchView(
        long id,
        SourceSystem source,
        Feed feed,
        LoadStatus status,
        int receivedCount,
        int appliedCount,
        int skippedCount,
        int rejectedCount,
        Integer controlCount,
        BigDecimal controlTotal,
        BigDecimal stagedTotal,
        UUID jobId,
        Instant startedAt,
        Instant finishedAt) {}
