package com.example.bpp.integration.internal.domain;

import com.example.bpp.shared.RejectReason;
import java.time.Instant;
import java.util.Objects;

/**
 * One row to write to {@code stg_record}.
 *
 * @param payload JSON text that {@code jsonb} accepts: the received object, or the received line as a
 *     JSON string when it was not an object
 * @param rejectReason set only when {@code status} is {@code REJECTED}
 */
public record StagedRecord(
        String sourceKey, Instant sourceUpdatedAt, String payload, StageStatus status, RejectReason rejectReason,
        String rejectDetail) {

    public StagedRecord {
        Objects.requireNonNull(sourceKey, "sourceKey");
        Objects.requireNonNull(sourceUpdatedAt, "sourceUpdatedAt");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(status, "status");
        if ((status == StageStatus.REJECTED) != (rejectReason != null)) {
            throw new IllegalArgumentException("A reject reason is required exactly for REJECTED records");
        }
    }
}
