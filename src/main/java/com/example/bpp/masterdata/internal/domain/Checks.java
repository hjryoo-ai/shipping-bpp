package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Collects every violation before failing, so a caller sees all of them at once. The service-level
 * checks repeat the request-format checks for callers that do not come through the web layer, and
 * keep values inside the column limits so a bad value is a {@code 400}, never a database error.
 */
final class Checks {

    private final List<Violation> errors = new ArrayList<>();

    void require(boolean condition, String pointer, String message) {
        if (!condition) {
            errors.add(Violation.at(pointer, message));
        }
    }

    void text(String value, int maxLength, String pointer) {
        require(!value.isBlank(), pointer, "must not be blank");
        require(value.length() <= maxLength, pointer, "must be at most " + maxLength + " characters");
    }

    void throwIfAny() {
        if (!errors.isEmpty()) {
            throw new ValidationFailedException(errors);
        }
    }

    /** Fits {@code numeric(precision, scale)}: at most {@code precision - scale} integer digits and {@code scale} decimals. */
    static boolean fits(BigDecimal value, int precision, int scale) {
        BigDecimal stripped = value.stripTrailingZeros();
        int decimals = Math.max(stripped.scale(), 0);
        int integerDigits = stripped.precision() - stripped.scale();
        return decimals <= scale && integerDigits <= precision - scale;
    }
}
