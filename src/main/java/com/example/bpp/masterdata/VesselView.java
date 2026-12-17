package com.example.bpp.masterdata;

import java.util.Objects;

/**
 * A vessel.
 *
 * @param imoNumber the IMO number, seven digits; unique
 * @param capacityCeu the capacity in CEU, always positive
 */
public record VesselView(long id, String imoNumber, String name, int capacityCeu, Ownership ownership, boolean active) {

    public VesselView {
        Objects.requireNonNull(imoNumber, "imoNumber");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(ownership, "ownership");
    }
}
