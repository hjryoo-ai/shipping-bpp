package com.example.bpp.shared;

/** Why a source record was rejected. Stored in {@code stg_record.reject_reason}. */
public enum RejectReason {
    PERIOD_CLOSED,
    UNKNOWN_REFERENCE,
    INVALID_CURRENCY,
    INVALID_PAYLOAD
}
