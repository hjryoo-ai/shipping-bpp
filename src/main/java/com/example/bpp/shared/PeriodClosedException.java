package com.example.bpp.shared;

import java.util.List;
import java.util.Objects;

/** HTTP 409. A closing or closed period would change, or be closed again (INV-C1). */
public final class PeriodClosedException extends DomainException {

    public static final String CODE = "period-closed";

    public PeriodClosedException(String detail) {
        super(CODE, Objects.requireNonNull(detail, "detail"), List.of());
    }
}
