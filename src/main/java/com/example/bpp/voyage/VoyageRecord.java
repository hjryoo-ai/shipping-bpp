package com.example.bpp.voyage;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One record of the {@code VOYAGES} feed, field for field as in {@code docs/05-integration-batch.md}
 * section 2. Any component may be {@code null}: {@link VoyageIngestion} rejects a missing or invalid
 * value instead of throwing.
 *
 * @param sourceKey unique within the source
 * @param updatedAt the last change at the source
 * @param deleted {@code true} when the source deleted the voyage; {@code null} means {@code false}
 * @param vesselImoNumber IMO number of an existing vessel
 * @param tradeCode code of an existing trade
 * @param loadPort UN/LOCODE of an existing port, or {@code null}
 * @param dischargePort UN/LOCODE of an existing port, or {@code null}
 * @param status {@code PLANNED}, {@code SAILING}, {@code COMPLETED} or {@code CANCELLED}; a text so that
 *     an unknown value is rejected by the ingestion, not by JSON parsing
 */
public record VoyageRecord(
        String sourceKey,
        Instant updatedAt,
        Boolean deleted,
        String voyageNo,
        String vesselImoNumber,
        String tradeCode,
        String loadPort,
        String dischargePort,
        LocalDate departureDate,
        LocalDate arrivalDate,
        String status) {

    public boolean isDeleted() {
        return Boolean.TRUE.equals(deleted);
    }
}
