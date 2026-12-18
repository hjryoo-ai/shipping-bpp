package com.example.bpp.deployment.internal.domain;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.Objects;

/** One stored assignment with the natural keys of its vessel and trade. */
public record AssignmentView(Period period, String vesselImoNumber, String tradeCode, BigDecimal voyages,
        BigDecimal capacityCeu, DeploymentSource source) {

    public AssignmentView {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(vesselImoNumber, "vesselImoNumber");
        Objects.requireNonNull(tradeCode, "tradeCode");
        Objects.requireNonNull(voyages, "voyages");
        Objects.requireNonNull(capacityCeu, "capacityCeu");
        Objects.requireNonNull(source, "source");
    }
}
