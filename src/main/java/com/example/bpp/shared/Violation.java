package com.example.bpp.shared;

import java.util.Objects;

/**
 * One entry of the {@code errors} list of a problem response.
 *
 * @param pointer where the error is, for example {@code lines[2].value} or
 *     {@code lines[2027-01/KR-EU/COST_PORT]}; {@code null} when it is not about one place
 * @param message why, in English
 */
public record Violation(String pointer, String message) {

    public Violation {
        Objects.requireNonNull(message, "message");
    }

    public static Violation at(String pointer, String message) {
        return new Violation(Objects.requireNonNull(pointer, "pointer"), message);
    }

    public static Violation of(String message) {
        return new Violation(null, message);
    }
}
