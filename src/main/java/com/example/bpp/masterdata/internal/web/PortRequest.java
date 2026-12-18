package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.NewPort;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Contract schema {@code PortInput}. */
record PortRequest(
        @NotNull @Pattern(regexp = "^[A-Z]{2}[A-Z0-9]{3}$") String unlocode,
        @NotBlank @Size(max = 100) String name) {

    NewPort toNewPort() {
        return new NewPort(unlocode, name);
    }
}
