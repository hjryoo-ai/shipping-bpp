package com.example.bpp.performance.internal.domain;

import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.Period;

/**
 * A month-end close failed for a reason other than a business rule. The message names the month, says
 * whether it was reopened (INV-C6) and gives {@link UserVisibleMessage#describe} of the cause, never the
 * cause's own text ({@code docs/01-architecture.md} section 5).
 */
final class CloseFailedException extends RuntimeException implements UserVisibleMessage {

    CloseFailedException(Period period, boolean reopened, Throwable cause) {
        super("Month-end close of " + period + " failed and the period "
                + (reopened ? "was reopened" : "could not be reopened; it reopens at the next restart")
                + ": " + UserVisibleMessage.describe(cause), cause);
    }
}
