package com.example.bpp.shared;

import java.util.List;
import java.util.Objects;

/** HTTP 409. A load of the same source and feed is already running (INV-L2). */
public final class LoadInProgressException extends DomainException {

    public static final String CODE = "load-in-progress";

    public LoadInProgressException(String detail) {
        super(CODE, Objects.requireNonNull(detail, "detail"), List.of());
    }
}
