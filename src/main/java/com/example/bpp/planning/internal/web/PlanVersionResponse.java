package com.example.bpp.planning.internal.web;

import com.example.bpp.planning.PlanVersionStatus;
import com.example.bpp.planning.PlanVersionType;
import com.example.bpp.planning.PlanVersionView;
import java.time.Instant;

/** Contract schema {@code PlanVersion}. */
record PlanVersionResponse(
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

    static PlanVersionResponse of(PlanVersionView version) {
        return new PlanVersionResponse(version.id(), version.code(), version.type(), version.fiscalYear(),
                version.status(), version.baseVersionId(), version.fxRateSetId(), version.description(),
                version.createdBy(), version.createdAt(), version.confirmedBy(), version.confirmedAt());
    }
}
