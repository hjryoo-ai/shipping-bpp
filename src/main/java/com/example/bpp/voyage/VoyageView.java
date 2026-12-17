package com.example.bpp.voyage;

import java.time.LocalDate;
import java.util.Objects;

/**
 * A voyage with the natural keys of what it refers to.
 *
 * @param voyageNo unique
 * @param vesselId with {@code vesselImoNumber}, the vessel; look up its capacity with
 *     {@code masterdata.Vessels#findById}
 * @param tradeId with {@code tradeCode}, the trade
 * @param loadPort UN/LOCODE; {@code null} when unknown
 * @param dischargePort UN/LOCODE; {@code null} when unknown
 * @param arrivalDate never before {@code departureDate}
 */
public record VoyageView(
        long id,
        String voyageNo,
        long vesselId,
        String vesselImoNumber,
        long tradeId,
        String tradeCode,
        String loadPort,
        String dischargePort,
        LocalDate departureDate,
        LocalDate arrivalDate,
        VoyageStatus status) {

    public VoyageView {
        Objects.requireNonNull(voyageNo, "voyageNo");
        Objects.requireNonNull(vesselImoNumber, "vesselImoNumber");
        Objects.requireNonNull(tradeCode, "tradeCode");
        Objects.requireNonNull(departureDate, "departureDate");
        Objects.requireNonNull(arrivalDate, "arrivalDate");
        Objects.requireNonNull(status, "status");
    }
}
