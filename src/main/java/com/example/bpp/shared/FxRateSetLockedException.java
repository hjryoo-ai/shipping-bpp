package com.example.bpp.shared;

import java.util.List;
import java.util.Objects;

/** HTTP 409. A locked FX rate set would change (INV-M1). */
public final class FxRateSetLockedException extends DomainException {

    public static final String CODE = "fx-rate-set-locked";

    public FxRateSetLockedException(String detail) {
        super(CODE, Objects.requireNonNull(detail, "detail"), List.of());
    }
}
