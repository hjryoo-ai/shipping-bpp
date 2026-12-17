package com.example.bpp.masterdata;

import java.util.Objects;

/** What {@link Vessels#create(NewVessel)} needs. A new vessel is active. */
public record NewVessel(String imoNumber, String name, int capacityCeu, Ownership ownership) {

    public NewVessel {
        Objects.requireNonNull(imoNumber, "imoNumber");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(ownership, "ownership");
    }
}
