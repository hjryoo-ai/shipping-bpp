package com.example.bpp.voyage;

import com.example.bpp.shared.IngestOutcome;

/**
 * Applies {@code VOYAGES} records to {@code voyage} ({@code docs/05-integration-batch.md} section 4,
 * "반영 API", where the full table and check order are).
 *
 * <p>Joins the caller's transaction and handles the record in a savepoint of it, so a rejected or failed
 * record never undoes other records of the same transaction; without a transaction, each call commits on
 * its own. Business rejections are returned, never thrown. Idempotent like actual lines (INV-A1): a
 * record replaces the stored voyage of the same ({@code sourceSystem}, {@code sourceKey}) only when its
 * {@code updatedAt} is newer.
 *
 * <ul>
 *   <li>{@code Rejected(INVALID_PAYLOAD)}: a missing value, an unknown status, an arrival before the
 *       departure, a text too long; a {@code voyageNo} used by a voyage of another source key; a delete
 *       of a voyage that actual lines are linked to
 *   <li>{@code Rejected(UNKNOWN_REFERENCE)}: unknown vessel, trade or port. Ports are never created
 *   <li>{@code Skipped}: the stored voyage is as new or newer; a delete of a voyage that does not exist
 *   <li>{@code Applied(true)}: a new voyage; {@code Applied(false)}: overwritten or deleted
 * </ul>
 */
public interface VoyageIngestion {

    /**
     * @param sourceSystem the source of the batch, for example {@code OPS}; at most 30 characters
     * @throws NullPointerException when {@code record} is {@code null}
     * @throws IllegalArgumentException when {@code sourceSystem} is blank or longer than 30 characters
     * @throws org.springframework.dao.DataAccessException on an unexpected database error, after the
     *     savepoint was rolled back; the caller's transaction is still usable
     */
    IngestOutcome ingest(String sourceSystem, VoyageRecord record);
}
