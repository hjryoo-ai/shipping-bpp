package com.example.bpp.masterdata;

import com.example.bpp.shared.IngestOutcome;

/**
 * Applies {@code FX_RATES} records to {@code fx_rate} ({@code docs/05-integration-batch.md} section 4,
 * "반영 API").
 *
 * <p>Joins the caller's transaction and handles the record in a savepoint of it, so a rejected or failed
 * record never undoes other records of the same transaction; without a transaction, each call commits on
 * its own. Business rejections are returned, never thrown.
 *
 * <ul>
 *   <li>{@code Rejected(INVALID_PAYLOAD)}: a missing value; a rate that is not positive or does not fit
 *       {@code numeric(19,8)}; a locked set, with "rate set locked" in the detail (INV-M1)
 *   <li>{@code Rejected(UNKNOWN_REFERENCE)}: no FX rate set with that code
 *   <li>{@code Rejected(INVALID_CURRENCY)}: not an ISO 4217 code
 *   <li>{@code Skipped}: the same rate (compared by value) is already stored, so a repeated load is
 *       {@code Skipped} (INV-L5)
 *   <li>{@code Applied(true)}: a new rate; {@code Applied(false)}: a different rate overwritten
 * </ul>
 */
public interface FxRateIngestion {

    /**
     * @throws NullPointerException when {@code record} is {@code null}
     * @throws org.springframework.dao.DataAccessException on an unexpected database error, after the
     *     savepoint was rolled back; the caller's transaction is still usable
     */
    IngestOutcome ingest(FxRateRecord record);
}
