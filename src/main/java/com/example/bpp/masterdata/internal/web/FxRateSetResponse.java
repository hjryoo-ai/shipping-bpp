package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.FxRateSetView;

/** Contract schema {@code FxRateSet}. */
record FxRateSetResponse(long id, String code, String description, boolean locked) {

    static FxRateSetResponse of(FxRateSetView set) {
        return new FxRateSetResponse(set.id(), set.code(), set.description(), set.locked());
    }
}
