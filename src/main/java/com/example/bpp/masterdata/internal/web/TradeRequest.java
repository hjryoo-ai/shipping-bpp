package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.NewTrade;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Contract schema {@code TradeInput}. */
record TradeRequest(
        @NotNull @Pattern(regexp = "^[A-Z0-9-]{2,20}$") String code,
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Size(max = 40) String originRegion,
        @NotBlank @Size(max = 40) String destinationRegion,
        @Min(1) Integer roundVoyageDays) {

    NewTrade toNewTrade() {
        return new NewTrade(code, name, originRegion, destinationRegion, roundVoyageDays);
    }
}
