package com.example.bpp.performance;

import com.example.bpp.shared.IngestOutcome;

/**
 * Applies {@code ACTUALS} records to {@code actual_line} ({@code docs/05-integration-batch.md} section 4,
 * "반영 API", where the full table and check order are).
 *
 * <p>Joins the caller's transaction and handles the record in a savepoint of it, so a rejected or failed
 * record never undoes other records of the same transaction; without a transaction, each call commits on
 * its own. Business rejections are returned, never thrown.
 *
 * <ul>
 *   <li>{@code Rejected(INVALID_PAYLOAD)}: a missing value; a quantity with more than 4 decimals; a value
 *       too large for {@code numeric(19,4)}
 *   <li>{@code Rejected(PERIOD_CLOSED)}: the record's month or the month of the line stored under the same
 *       source key is {@code CLOSING} or {@code CLOSED}, for writes and deletes alike (INV-A2, INV-A6)
 *   <li>{@code Rejected(UNKNOWN_REFERENCE)}: unknown trade, account or voyage number (INV-A3)
 *   <li>{@code Rejected(INVALID_CURRENCY)}: the currency breaks the account unit rule (INV-A4)
 *   <li>{@code Skipped}: the stored line is as new or newer (INV-A1); a delete of a line that does not exist
 *   <li>{@code Applied(true)}: a new line; {@code Applied(false)}: overwritten by a newer version, or deleted
 *       (INV-A6)
 * </ul>
 *
 * Amounts are normalized to the currency's fraction digits {@code HALF_UP} like plan lines; negative
 * values are accepted (INV-A5). The write is {@code docs/sql/actual-upsert.sql}.
 */
public interface ActualIngestion {

    /**
     * @param sourceSystem the source of the batch, for example {@code CARGO}; at most 30 characters
     * @param loadBatchId the load batch the record came in; stored as a reference number
     * @throws NullPointerException when {@code record} is {@code null}
     * @throws IllegalArgumentException when {@code sourceSystem} is blank or longer than 30 characters
     * @throws org.springframework.dao.DataAccessException on an unexpected database error, after the
     *     savepoint was rolled back; the caller's transaction is still usable
     */
    IngestOutcome ingest(String sourceSystem, ActualRecord record, long loadBatchId);
}
