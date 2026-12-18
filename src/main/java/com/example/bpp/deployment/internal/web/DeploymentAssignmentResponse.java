package com.example.bpp.deployment.internal.web;

import com.example.bpp.deployment.internal.domain.AssignmentView;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Precision;
import java.math.BigDecimal;

/** Contract schema {@code DeploymentAssignment}; voyages and capacity with 2 decimals. */
record DeploymentAssignmentResponse(Period period, String vesselImoNumber, String tradeCode, BigDecimal voyages,
        BigDecimal capacityCeu, String source) {

    static DeploymentAssignmentResponse of(AssignmentView view) {
        return new DeploymentAssignmentResponse(view.period(), view.vesselImoNumber(), view.tradeCode(),
                Precision.QUANTITY.round(view.voyages()), Precision.QUANTITY.round(view.capacityCeu()),
                view.source().name());
    }
}
