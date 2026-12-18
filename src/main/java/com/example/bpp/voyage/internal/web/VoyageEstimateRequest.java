package com.example.bpp.voyage.internal.web;

import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.voyage.BunkerConsumption;
import com.example.bpp.voyage.EstimateLineInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.util.List;

/** Contract schema {@code VoyageEstimateInput}. Business rules are checked by {@code VoyageEstimates}. */
record VoyageEstimateRequest(@NotNull List<@NotNull @Valid Line> lines, @Valid Bunker bunker) {

    List<EstimateLineInput> toLines() {
        return lines.stream().map(line -> new EstimateLineInput(line.accountCode(), line.value(), line.currency())).toList();
    }

    BunkerConsumption toBunker() {
        return bunker == null ? null : new BunkerConsumption(bunker.tons(), bunker.fuelGrade());
    }

    record Line(@NotBlank String accountCode, @NotNull BigDecimal value, @Pattern(regexp = "^[A-Z]{3}$") String currency) {}

    record Bunker(@NotNull BigDecimal tons, @NotNull FuelGrade fuelGrade) {}
}
