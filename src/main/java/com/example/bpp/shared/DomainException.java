package com.example.bpp.shared;

import java.util.List;
import java.util.Objects;

/**
 * A business-rule violation. Each subclass is one error code of {@code docs/01-architecture.md}
 * section 8. The {@code platform} module turns these into RFC 9457 problem responses with an
 * exhaustive {@code switch}, so adding a subclass is a compile error until it is mapped.
 *
 * <p>The message is the problem {@code detail}. {@link #errors()} is the problem {@code errors} list;
 * it is empty for codes that do not carry one.
 */
public abstract sealed class DomainException extends RuntimeException
        permits ValidationFailedException,
                NotFoundException,
                PlanVersionNotDraftException,
                PeriodClosedException,
                FxRateSetLockedException,
                LoadInProgressException,
                PlanVersionNotConfirmableException,
                FxRateMissingException,
                ClosePreconditionsFailedException {

    private final String code;
    private final transient List<Violation> errors;

    DomainException(String code, String detail, List<Violation> errors) {
        super(detail);
        this.code = Objects.requireNonNull(code, "code");
        this.errors = List.copyOf(errors);
    }

    static List<Violation> requireNotEmpty(List<Violation> errors) {
        Objects.requireNonNull(errors, "errors");
        if (errors.isEmpty()) {
            throw new IllegalArgumentException("errors must not be empty");
        }
        return errors;
    }

    /** The error code, for example {@code plan-version-not-draft}. */
    public final String code() {
        return code;
    }

    /** The problem {@code detail}; may be {@code null} for codes that explain themselves in {@link #errors()}. */
    public final String detail() {
        return getMessage();
    }

    /** Where and why, one entry per violated rule. Immutable. */
    public final List<Violation> errors() {
        return errors;
    }
}
