package com.example.bpp.integration.internal.domain;

import com.example.bpp.shared.RejectReason;

/** A {@code REJECTED} staged record. */
public record RejectedRecordView(String sourceKey, RejectReason reason, String detail) {}
