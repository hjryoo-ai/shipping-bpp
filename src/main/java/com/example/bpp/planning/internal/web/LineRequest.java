package com.example.bpp.planning.internal.web;

import com.example.bpp.planning.PlanLineInput;
import com.example.bpp.shared.Period;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

/**
 * Contract schema {@code LineInput}. {@code value} must be present; {@code null} deletes the line, so
 * a forgotten field is refused rather than read as a deletion.
 */
record LineRequest(
        @NotNull Period period,
        @NotBlank String tradeCode,
        @NotBlank String accountCode,
        @JsonProperty(required = true) BigDecimal value,
        @Pattern(regexp = "^[A-Z]{3}$") String currency) {

    PlanLineInput toInput() {
        return new PlanLineInput(period, tradeCode, accountCode, value, currency);
    }
}
