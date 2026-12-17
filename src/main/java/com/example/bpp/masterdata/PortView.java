package com.example.bpp.masterdata;

import java.util.Objects;

/**
 * A port.
 *
 * @param unlocode the UN/LOCODE, five characters; unique
 */
public record PortView(long id, String unlocode, String name) {

    public PortView {
        Objects.requireNonNull(unlocode, "unlocode");
        Objects.requireNonNull(name, "name");
    }
}
