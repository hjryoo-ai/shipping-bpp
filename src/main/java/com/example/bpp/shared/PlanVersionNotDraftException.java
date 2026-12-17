package com.example.bpp.shared;

import java.util.List;
import java.util.Objects;

/** HTTP 409. A CONFIRMED plan version or its lines would change (INV-P1, INV-D2). */
public final class PlanVersionNotDraftException extends DomainException {

    public static final String CODE = "plan-version-not-draft";

    public PlanVersionNotDraftException(String detail) {
        super(CODE, Objects.requireNonNull(detail, "detail"), List.of());
    }
}
