package com.example.bpp.deployment.internal.web;

import com.example.bpp.deployment.internal.domain.AssignmentInput;
import com.example.bpp.shared.Period;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

/** Contract schema {@code DeploymentAssignmentInput}. Business rules are checked by the service. */
record DeploymentAssignmentRequest(
        @NotNull Period period,
        @NotBlank @Pattern(regexp = "^[0-9]{7}$") String vesselImoNumber,
        @NotBlank String tradeCode,
        @NotNull BigDecimal voyages) {

    AssignmentInput toInput() {
        return new AssignmentInput(period, vesselImoNumber, tradeCode, voyages);
    }
}
