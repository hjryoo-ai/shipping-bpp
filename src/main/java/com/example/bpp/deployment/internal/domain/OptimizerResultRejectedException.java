package com.example.bpp.deployment.internal.domain;

import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import java.util.List;

/**
 * An optimizer's result broke a rule and nothing was saved ({@code docs/02-domain-model.md} section 7).
 * The message is {@code "Optimizer result rejected: "} and the violations, written like
 * {@link UserVisibleMessage#describe} writes the errors of a domain exception. The violations never repeat
 * a value the optimizer sent that was not recognized.
 */
final class OptimizerResultRejectedException extends RuntimeException implements UserVisibleMessage {

    private static final String HEAD = "Optimizer result rejected";

    OptimizerResultRejectedException(List<Violation> violations) {
        super(UserVisibleMessage.describe(new ValidationFailedException(HEAD, violations)));
    }
}
