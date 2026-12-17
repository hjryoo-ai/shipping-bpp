package com.example.bpp.planning;

import java.time.Instant;
import java.util.Objects;

/**
 * A plan version without its lines ({@code docs/02-domain-model.md} section 3).
 *
 * @param code unique, {@code ^[A-Z0-9-]{3,40}$}
 * @param fiscalYear the calendar year every line's month lies in (INV-P2)
 * @param baseVersionId the version this one was copied from; {@code null} when it was not copied
 * @param fxRateSetId the FX rate set pinned to this version; locked once the version is confirmed (INV-P7)
 * @param description {@code null} when there is none
 * @param confirmedBy {@code null} unless {@code CONFIRMED}
 * @param confirmedAt {@code null} unless {@code CONFIRMED}
 */
public record PlanVersionView(
        long id,
        String code,
        PlanVersionType type,
        int fiscalYear,
        PlanVersionStatus status,
        Long baseVersionId,
        long fxRateSetId,
        String description,
        String createdBy,
        Instant createdAt,
        String confirmedBy,
        Instant confirmedAt) {

    public PlanVersionView {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    public boolean isDraft() {
        return status == PlanVersionStatus.DRAFT;
    }

    public boolean isConfirmed() {
        return status == PlanVersionStatus.CONFIRMED;
    }
}
