package com.example.bpp.deployment.internal.domain;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;

/**
 * One line of a {@code PUT} on the deployment plan, as the caller wrote it. Checked by the service.
 *
 * @param voyages {@code 0} stores nothing and only marks the month as replaced
 */
public record AssignmentInput(Period period, String vesselImoNumber, String tradeCode, BigDecimal voyages) {}
