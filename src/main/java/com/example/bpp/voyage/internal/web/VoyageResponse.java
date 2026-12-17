package com.example.bpp.voyage.internal.web;

import com.example.bpp.voyage.VoyageStatus;
import com.example.bpp.voyage.VoyageView;
import java.time.LocalDate;

/** Contract schema {@code Voyage}. */
record VoyageResponse(
        long id,
        String voyageNo,
        String vesselImoNumber,
        String tradeCode,
        String loadPort,
        String dischargePort,
        LocalDate departureDate,
        LocalDate arrivalDate,
        VoyageStatus status) {

    static VoyageResponse of(VoyageView voyage) {
        return new VoyageResponse(voyage.id(), voyage.voyageNo(), voyage.vesselImoNumber(), voyage.tradeCode(),
                voyage.loadPort(), voyage.dischargePort(), voyage.departureDate(), voyage.arrivalDate(),
                voyage.status());
    }
}
