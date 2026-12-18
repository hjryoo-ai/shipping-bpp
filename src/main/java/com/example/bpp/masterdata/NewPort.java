package com.example.bpp.masterdata;

import java.util.Objects;

/** What {@link Ports#create(NewPort)} needs. */
public record NewPort(String unlocode, String name) {

    public NewPort {
        Objects.requireNonNull(unlocode, "unlocode");
        Objects.requireNonNull(name, "name");
    }
}
