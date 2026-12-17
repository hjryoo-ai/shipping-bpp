package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.NewFxRateSet;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Contract schema {@code FxRateSetInput}. */
record FxRateSetRequest(@NotBlank @Size(max = 40) String code, @Size(max = 200) String description) {

    NewFxRateSet toNewFxRateSet() {
        return new NewFxRateSet(code, description);
    }
}
