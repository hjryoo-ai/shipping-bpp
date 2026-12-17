package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.NewVessel;
import com.example.bpp.masterdata.Ownership;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Contract schema {@code VesselInput}. */
record VesselRequest(
        @NotNull @Pattern(regexp = "^[0-9]{7}$") String imoNumber,
        @NotBlank @Size(max = 100) String name,
        @NotNull @Min(1) Integer capacityCeu,
        @NotNull Ownership ownership) {

    NewVessel toNewVessel() {
        return new NewVessel(imoNumber, name, capacityCeu, ownership);
    }
}
