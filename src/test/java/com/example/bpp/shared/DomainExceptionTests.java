package com.example.bpp.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DomainExceptionTests {

    private static final List<Violation> ONE = List.of(Violation.at("lines[0].value", "must not be negative"));

    @Test
    void eachSubclassCarriesItsCode() {
        assertThat(new ValidationFailedException(ONE).code()).isEqualTo("validation-failed");
        assertThat(new NotFoundException("Job", 7).code()).isEqualTo("not-found");
        assertThat(new PlanVersionNotDraftException("x").code()).isEqualTo("plan-version-not-draft");
        assertThat(new PeriodClosedException("x").code()).isEqualTo("period-closed");
        assertThat(new FxRateSetLockedException("x").code()).isEqualTo("fx-rate-set-locked");
        assertThat(new LoadInProgressException("x").code()).isEqualTo("load-in-progress");
        assertThat(new PlanVersionNotConfirmableException(ONE).code()).isEqualTo("plan-version-not-confirmable");
        assertThat(new FxRateMissingException(ONE).code()).isEqualTo("fx-rate-missing");
        assertThat(new ClosePreconditionsFailedException(ONE).code()).isEqualTo("close-preconditions-failed");
    }

    @Test
    void notFoundNamesTheResource() {
        assertThat(new NotFoundException("Plan version", 7).detail()).isEqualTo("Plan version 7 not found");
    }

    @Test
    void codesWithAnErrorListRequireAtLeastOneError() {
        assertThatThrownBy(() -> new ValidationFailedException(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlanVersionNotConfirmableException(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FxRateMissingException(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClosePreconditionsFailedException(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsAnImmutableCopyOfTheErrors() {
        List<Violation> errors = new ArrayList<>(ONE);
        ValidationFailedException e = new ValidationFailedException(errors);
        errors.add(Violation.of("later"));

        assertThat(e.errors()).containsExactlyElementsOf(ONE);
        assertThatThrownBy(() -> e.errors().add(Violation.of("x"))).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void codesWithoutAnErrorListHaveNone() {
        assertThat(new PeriodClosedException("Period 2027-01 is closed").errors()).isEmpty();
        assertThat(new PeriodClosedException("Period 2027-01 is closed").detail()).isEqualTo("Period 2027-01 is closed");
    }
}
