package com.example.bpp.masterdata;

import java.util.List;
import java.util.Optional;

/**
 * Trades. Every method joins the caller's transaction when there is one.
 */
public interface Trades {

    /** All trades ordered by code. */
    List<TradeView> list();

    Optional<TradeView> findById(long id);

    Optional<TradeView> findByCode(String code);

    /**
     * Creates an active trade.
     *
     * @throws com.example.bpp.shared.ValidationFailedException at {@code code} when a trade with that
     *     code exists or the code does not match {@code ^[A-Z0-9-]{2,20}$}, or at
     *     {@code roundVoyageDays} when it is not positive
     */
    TradeView create(NewTrade trade);
}
