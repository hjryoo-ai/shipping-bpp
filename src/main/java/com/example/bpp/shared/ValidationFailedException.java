package com.example.bpp.shared;

import java.util.List;

/**
 * HTTP 400. The request is malformed or breaks a format or business rule that is reported per field,
 * for example INV-P2 to INV-P5 in a bulk line update. {@link #errors()} lists every violation, not
 * only the first.
 */
public final class ValidationFailedException extends DomainException {

    public static final String CODE = "validation-failed";

    public ValidationFailedException(List<Violation> errors) {
        this(null, errors);
    }

    public ValidationFailedException(String detail, List<Violation> errors) {
        super(CODE, detail, requireNotEmpty(errors));
    }

    /** One violation at {@code pointer}. */
    public static ValidationFailedException at(String pointer, String message) {
        return new ValidationFailedException(List.of(Violation.at(pointer, message)));
    }
}
