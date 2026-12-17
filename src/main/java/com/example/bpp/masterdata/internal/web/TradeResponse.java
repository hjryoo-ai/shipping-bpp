package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.TradeView;

/** Contract schema {@code Trade}. {@code roundVoyageDays} is {@code null} when unknown. */
record TradeResponse(
        long id,
        String code,
        String name,
        String originRegion,
        String destinationRegion,
        Integer roundVoyageDays,
        boolean active) {

    static TradeResponse of(TradeView trade) {
        return new TradeResponse(trade.id(), trade.code(), trade.name(), trade.originRegion(),
                trade.destinationRegion(), trade.roundVoyageDays(), trade.active());
    }
}
