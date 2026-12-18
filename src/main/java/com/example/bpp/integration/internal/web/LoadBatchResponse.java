package com.example.bpp.integration.internal.web;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.LoadBatchView;
import com.example.bpp.integration.internal.domain.LoadStatus;
import com.example.bpp.integration.internal.domain.SourceSystem;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Contract schema {@code LoadBatch}. Totals are written as stored, without trailing zeros
 * ({@code "16843800"}).
 */
record LoadBatchResponse(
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
        Instant startedAt,
        Instant finishedAt) {

    static LoadBatchResponse of(LoadBatchView batch) {
        return new LoadBatchResponse(batch.id(), batch.source(), batch.feed(), batch.status(), batch.receivedCount(),
                batch.appliedCount(), batch.skippedCount(), batch.rejectedCount(), batch.controlCount(),
                plain(batch.controlTotal()), plain(batch.stagedTotal()), batch.startedAt(), batch.finishedAt());
    }

    static BigDecimal plain(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
