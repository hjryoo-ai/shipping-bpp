package com.example.bpp.shared;

import java.util.Objects;

/**
 * The result of ingesting one source record (voyage, actual line or FX rate).
 *
 * <ul>
 *   <li>{@link Applied}: written; {@code inserted} is {@code false} when an existing row was overwritten.
 *   <li>{@link Skipped}: same source key with the same or an older {@code updatedAt} (INV-A1).
 *   <li>{@link Rejected}: not written, with a reason (INV-A2 to INV-A4, INV-L4).
 * </ul>
 */
public sealed interface IngestOutcome {

    record Applied(boolean inserted) implements IngestOutcome {}

    record Skipped() implements IngestOutcome {}

    record Rejected(RejectReason reason, String detail) implements IngestOutcome {

        public Rejected {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
