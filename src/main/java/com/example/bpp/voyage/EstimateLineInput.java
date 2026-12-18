package com.example.bpp.voyage;

import java.math.BigDecimal;

/**
 * One account value of a voyage estimate, as the caller wrote it. Nothing is checked here: the service
 * checks every line and reports each problem with its index (see {@link VoyageEstimates#replace}).
 *
 * @param currency ISO 4217 code; required for a {@code MONEY} account, absent otherwise (INV-P4)
 */
public record EstimateLineInput(String accountCode, BigDecimal value, String currency) {}
