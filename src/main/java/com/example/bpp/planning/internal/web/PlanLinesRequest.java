package com.example.bpp.planning.internal.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/**
 * Request body of {@code putPlanLines}. The upper limit on lines is {@code bpp.plan.max-lines-per-request}
 * and is checked by the service.
 */
record PlanLinesRequest(@NotEmpty List<@NotNull @Valid LineRequest> lines) {}
