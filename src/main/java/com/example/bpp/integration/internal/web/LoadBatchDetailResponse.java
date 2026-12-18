package com.example.bpp.integration.internal.web;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.LoadBatchView;
import com.example.bpp.integration.internal.domain.LoadStatus;
import com.example.bpp.integration.internal.domain.RejectedRecordView;
import com.example.bpp.integration.internal.domain.SourceSystem;
import com.example.bpp.shared.RejectReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Contract schema {@code LoadBatchDetail}: {@code LoadBatch} and at most the first 200 rejected records. */
record LoadBatchDetailResponse(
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
        Instant finishedAt,
        List<Rejected> rejected) {

    record Rejected(String sourceKey, RejectReason reason, String detail) {

        static Rejected of(RejectedRecordView record) {
            return new Rejected(record.sourceKey(), record.reason(), record.detail());
        }
    }

    static LoadBatchDetailResponse of(LoadBatchView batch, List<RejectedRecordView> rejected) {
        return new LoadBatchDetailResponse(batch.id(), batch.source(), batch.feed(), batch.status(),
                batch.receivedCount(), batch.appliedCount(), batch.skippedCount(), batch.rejectedCount(),
                batch.controlCount(), LoadBatchResponse.plain(batch.controlTotal()),
                LoadBatchResponse.plain(batch.stagedTotal()), batch.startedAt(), batch.finishedAt(),
                rejected.stream().map(Rejected::of).toList());
    }
}
