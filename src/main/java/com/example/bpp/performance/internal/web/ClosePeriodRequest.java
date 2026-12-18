package com.example.bpp.performance.internal.web;

import jakarta.validation.constraints.NotNull;

/** The request body of {@code closePeriod}. */
record ClosePeriodRequest(@NotNull Long planVersionId) {}
