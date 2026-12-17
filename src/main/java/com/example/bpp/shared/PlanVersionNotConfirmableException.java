package com.example.bpp.shared;

import java.util.List;

/** HTTP 422. Confirmation conditions are not met; one error per violated condition (INV-P6). */
public final class PlanVersionNotConfirmableException extends DomainException {

    public static final String CODE = "plan-version-not-confirmable";

    public PlanVersionNotConfirmableException(List<Violation> errors) {
        this(null, errors);
    }

    public PlanVersionNotConfirmableException(String detail, List<Violation> errors) {
        super(CODE, detail, requireNotEmpty(errors));
    }
}
