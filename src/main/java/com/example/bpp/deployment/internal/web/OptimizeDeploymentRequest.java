package com.example.bpp.deployment.internal.web;

import com.example.bpp.shared.Period;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request body of {@code optimizeDeployment}: 1 to 12 months. */
record OptimizeDeploymentRequest(@NotEmpty @Size(max = 12) List<@NotNull Period> periods) {}
