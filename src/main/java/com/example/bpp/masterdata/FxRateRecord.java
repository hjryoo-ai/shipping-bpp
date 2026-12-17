package com.example.bpp.masterdata;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * One record of the {@code FX_RATES} feed, field for field as in {@code docs/05-integration-batch.md}
 * section 2. Any component may be {@code null}: {@link FxRateIngestion} rejects a missing value instead
 * of throwing.
 *
 * @param sourceKey unique within the source, for example {@code FY2027-BUDGET/2027-01/EUR}
 * @param updatedAt the last change at the source
 * @param fxRateSetCode the code of an existing FX rate set
 * @param currency an ISO 4217 code
 * @param rateToUsd {@code 1 currency = rateToUsd USD}
 */
public record FxRateRecord(
        String sourceKey,
        Instant updatedAt,
        String fxRateSetCode,
        Period period,
        String currency,
        BigDecimal rateToUsd) {}
