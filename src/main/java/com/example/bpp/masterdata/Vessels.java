package com.example.bpp.masterdata;

import java.util.List;
import java.util.Optional;

/**
 * Vessels. Every method joins the caller's transaction when there is one.
 */
public interface Vessels {

    /** All vessels ordered by IMO number. */
    List<VesselView> list();

    Optional<VesselView> findById(long id);

    Optional<VesselView> findByImoNumber(String imoNumber);

    /**
     * Creates an active vessel.
     *
     * @throws com.example.bpp.shared.ValidationFailedException at {@code imoNumber} when a vessel with
     *     that IMO number exists, or at {@code capacityCeu} when it is not positive
     */
    VesselView create(NewVessel vessel);
}
