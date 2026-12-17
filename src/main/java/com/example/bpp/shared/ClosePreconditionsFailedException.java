package com.example.bpp.shared;

import java.util.List;

/** HTTP 422. Month-end close preconditions are not met; one error per violated condition (INV-C2 to INV-C5). */
public final class ClosePreconditionsFailedException extends DomainException {

    public static final String CODE = "close-preconditions-failed";

    public ClosePreconditionsFailedException(List<Violation> errors) {
        this(null, errors);
    }

    public ClosePreconditionsFailedException(String detail, List<Violation> errors) {
        super(CODE, detail, requireNotEmpty(errors));
    }
}
