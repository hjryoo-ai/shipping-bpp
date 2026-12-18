package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.PortView;

/** Contract schema {@code Port}. */
record PortResponse(long id, String unlocode, String name) {

    static PortResponse of(PortView port) {
        return new PortResponse(port.id(), port.unlocode(), port.name());
    }
}
