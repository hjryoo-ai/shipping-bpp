package com.example.bpp.planning;

/**
 * What {@link PlanVersions#create(NewPlanVersion, String)} needs. Every component is checked by the
 * service, so a caller outside the web layer gets the same {@code 400} errors.
 *
 * @param code unique, {@code ^[A-Z0-9-]{3,40}$}
 * @param fiscalYear 2000 to 2100; when copying, it must equal the base version's fiscal year
 * @param baseVersionId the version to copy lines from (INV-P8); {@code null} for an empty version
 * @param fxRateSetId the FX rate set to pin; {@code null} only when copying, and then the base version's
 *     set is pinned
 * @param description at most 200 characters; {@code null} for none
 */
public record NewPlanVersion(
        String code, PlanVersionType type, Integer fiscalYear, Long baseVersionId, Long fxRateSetId, String description) {}
