package com.example.bpp.performance;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * One record of the {@code ACTUALS} feed, field for field as in {@code docs/05-integration-batch.md}
 * section 2. Any component may be {@code null}: {@link ActualIngestion} rejects a missing or invalid
 * value instead of throwing.
 *
 * @param sourceKey unique within the source
 * @param updatedAt the last change at the source
 * @param deleted {@code true} when the source deleted the line (INV-A6); {@code null} means {@code false}
 * @param tradeCode code of an existing trade
 * @param voyageNo number of an existing voyage, or {@code null} for a line without a voyage
 * @param accountCode code of one of the ten accounts
 * @param value may be negative (INV-A5)
 * @param currency required for a {@code MONEY} account, absent otherwise (INV-A4)
 */
public record ActualRecord(
        String sourceKey,
        Instant updatedAt,
        Boolean deleted,
        Period period,
        String tradeCode,
        String voyageNo,
        String accountCode,
        BigDecimal value,
        String currency) {

    public boolean isDeleted() {
        return Boolean.TRUE.equals(deleted);
    }
}
