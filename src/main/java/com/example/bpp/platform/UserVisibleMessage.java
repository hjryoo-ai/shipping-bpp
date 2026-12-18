package com.example.bpp.platform;

import com.example.bpp.shared.DomainException;
import com.example.bpp.shared.Violation;
import java.util.List;
import java.util.Objects;

/**
 * Marks an exception whose message may be shown to users, for example as {@code Job.errorMessage}
 * ({@code docs/01-architecture.md} section 5, "작업의 실패 사유"). Anyone with {@code bpp.read} sees
 * that text, so the message of any other exception is never shown: it may hold SQL, request URLs or
 * response bodies.
 *
 * <p>There is nothing to implement: {@link Throwable#getMessage()} already is the one method. A module
 * keeps its own exception class under {@code internal} and lets it implement this interface:
 *
 * <pre>{@code
 * final class OptimizerCallFailedException extends RuntimeException implements UserVisibleMessage {
 *     OptimizerCallFailedException(int attempts, int status, Throwable cause) {
 *         super("Optimizer call failed after " + attempts + " attempt(s): HTTP " + status, cause);
 *     }
 * }
 * }</pre>
 *
 * <p>The implementing class builds the message itself, from values it knows to be harmless. It never
 * puts in URLs or hosts, credentials, cursors or tokens, file paths, SQL, payloads or response bodies,
 * nor the message of another exception; a lower exception is attached as the {@code cause} only, which
 * reaches the server log and nothing else.
 */
public interface UserVisibleMessage {

    /** How many {@link DomainException#errors()} entries {@link #describe} writes before cutting off. */
    int MAX_ERRORS = 20;

    /** Implemented by {@link Throwable}. Written for users; see the class comment for what it never holds. */
    String getMessage();

    /**
     * The text that may be shown to users for {@code failure}. Only {@code failure} itself is looked at,
     * never its causes.
     *
     * <ul>
     *   <li>A {@link DomainException}: its detail; with {@link DomainException#errors() errors}, the
     *       detail (or the code when there is none), {@code ": "} and the entries joined by {@code "; "},
     *       each {@code "pointer: message"} or just {@code "message"}, at most {@value #MAX_ERRORS} then
     *       {@code "; and N more"}.
     *   <li>A {@link UserVisibleMessage} with a message: that message.
     *   <li>Anything else: {@code "unexpected error (<simple class name>), see the server log"}.
     * </ul>
     */
    static String describe(Throwable failure) {
        Objects.requireNonNull(failure, "failure");
        if (failure instanceof DomainException domain) {
            return describeDomain(domain);
        }
        if (failure instanceof UserVisibleMessage visible && hasText(visible.getMessage())) {
            return visible.getMessage();
        }
        return unexpected(failure);
    }

    private static String unexpected(Throwable failure) {
        return "unexpected error (" + typeName(failure.getClass()) + "), see the server log";
    }

    private static String describeDomain(DomainException e) {
        List<Violation> errors = e.errors();
        String head = hasText(e.detail()) ? e.detail() : e.code();
        if (errors.isEmpty()) {
            return head;
        }
        StringBuilder text = new StringBuilder(head).append(": ");
        int shown = Math.min(errors.size(), MAX_ERRORS);
        for (int i = 0; i < shown; i++) {
            Violation error = errors.get(i);
            if (i > 0) {
                text.append("; ");
            }
            if (error.pointer() != null) {
                text.append(error.pointer()).append(": ");
            }
            text.append(error.message());
        }
        if (errors.size() > shown) {
            text.append("; and ").append(errors.size() - shown).append(" more");
        }
        return text.toString();
    }

    /** The simple name; for an anonymous class, the simple name of the nearest named superclass. */
    private static String typeName(Class<?> type) {
        Class<?> named = type;
        while (named.getSimpleName().isEmpty() && named.getSuperclass() != null) {
            named = named.getSuperclass();
        }
        return named.getSimpleName();
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }
}
