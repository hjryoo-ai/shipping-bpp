package com.example.bpp.planning;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;

/**
 * One line of a bulk line update, as the caller wrote it. Nothing is checked here: the service checks
 * every line and reports each problem with its index (see {@link PlanVersions#putLines}).
 *
 * @param value {@code null} deletes the line
 * @param currency ISO 4217 code; required for a {@code MONEY} account, absent otherwise (INV-P4)
 */
public record PlanLineInput(Period period, String tradeCode, String accountCode, BigDecimal value, String currency) {}
