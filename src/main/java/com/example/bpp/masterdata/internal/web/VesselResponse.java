package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.Ownership;
import com.example.bpp.masterdata.VesselView;

/** Contract schema {@code Vessel}. */
record VesselResponse(long id, String imoNumber, String name, int capacityCeu, Ownership ownership, boolean active) {

    static VesselResponse of(VesselView vessel) {
        return new VesselResponse(vessel.id(), vessel.imoNumber(), vessel.name(), vessel.capacityCeu(),
                vessel.ownership(), vessel.active());
    }
}
