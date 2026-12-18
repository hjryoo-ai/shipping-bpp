package com.example.bpp.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** {@code docs/01-architecture.md} section 5, "작업의 실패 사유". */
class UserVisibleMessageTests {

    static final class Visible extends RuntimeException implements UserVisibleMessage {

        Visible(String message) {
            super(message);
        }
    }

    @Test
    void writesTheDetailBeforeTheErrorsOfADomainException() {
        ValidationFailedException e = new ValidationFailedException("2 lines are invalid", List.of(
                Violation.at("lines[0].value", "must not be negative"),
                Violation.of("period is closed")));

        assertThat(UserVisibleMessage.describe(e))
                .isEqualTo("2 lines are invalid: lines[0].value: must not be negative; period is closed");
    }

    @Test
    void cutsTheErrorsAfterTwenty() {
        List<Violation> errors = IntStream.rangeClosed(1, 25).mapToObj(i -> Violation.at("lines[" + i + "]", "bad")).toList();

        String text = UserVisibleMessage.describe(new ValidationFailedException(errors));

        assertThat(text).startsWith("validation-failed: lines[1]: bad; lines[2]: bad")
                .contains("lines[20]: bad; and 5 more")
                .doesNotContain("lines[21]");
    }

    @Test
    void fallsBackToTheGenericTextForAMarkedExceptionWithoutMessage() {
        assertThat(UserVisibleMessage.describe(new Visible(" ")))
                .isEqualTo("unexpected error (Visible), see the server log");
        assertThat(UserVisibleMessage.describe(new Visible("Fetching CARGO ACTUALS failed: HTTP 503")))
                .isEqualTo("Fetching CARGO ACTUALS failed: HTTP 503");
    }

    @Test
    void namesOnlyTheTypeOfAnyOtherFailure() {
        RuntimeException anonymous = new IllegalArgumentException("password=s3cr3t") {};

        assertThat(UserVisibleMessage.describe(anonymous)).isEqualTo("unexpected error (IllegalArgumentException), see the server log");
        assertThat(UserVisibleMessage.describe(new StackOverflowError("deep"))).isEqualTo("unexpected error (StackOverflowError), see the server log");
        assertThat(UserVisibleMessage.describe(new Exception("select * from job", new Visible("visible"))))
                .isEqualTo("unexpected error (Exception), see the server log");
    }
}
