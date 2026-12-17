package com.example.bpp.shared;

import java.util.List;

/** HTTP 422. A conversion needs an FX rate that does not exist; one error per currency and month. */
public final class FxRateMissingException extends DomainException {

    public static final String CODE = "fx-rate-missing";

    public FxRateMissingException(List<Violation> errors) {
        this(null, errors);
    }

    public FxRateMissingException(String detail, List<Violation> errors) {
        super(CODE, detail, requireNotEmpty(errors));
    }
}
