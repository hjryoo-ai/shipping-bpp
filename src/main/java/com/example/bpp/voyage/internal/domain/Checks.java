package com.example.bpp.voyage.internal.domain;

import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Collects every violation before failing, so a caller sees all of them at once. */
final class Checks {

    private final List<Violation> errors = new ArrayList<>();

    void add(String pointer, String message) {
        errors.add(Violation.at(pointer, message));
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
