package com.example.bpp.integration.internal.domain;

/** States of one staged record ({@code stg_record.status}). */
public enum StageStatus {
    RECEIVED,
    APPLIED,
    SKIPPED,
    REJECTED
}
