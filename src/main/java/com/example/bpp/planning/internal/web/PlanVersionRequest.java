package com.example.bpp.planning.internal.web;

import com.example.bpp.planning.NewPlanVersion;
import com.example.bpp.planning.PlanVersionType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Contract schema {@code PlanVersionInput}. */
record PlanVersionRequest(
        @NotNull @Pattern(regexp = "^[A-Z0-9-]{3,40}$") String code,
        @NotNull PlanVersionType type,
        @NotNull @Min(2000) @Max(2100) Integer fiscalYear,
        Long baseVersionId,
        Long fxRateSetId,
        @Size(max = 200) String description) {

    NewPlanVersion toNewPlanVersion() {
        return new NewPlanVersion(code, type, fiscalYear, baseVersionId, fxRateSetId, description);
    }
}
