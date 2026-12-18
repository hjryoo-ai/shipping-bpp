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

    /**
     * Makes the vessel active or inactive. Only {@code active} changes; setting the value it already has
     * changes nothing. Concurrent calls for the same vessel run one after the other (row lock). An inactive
     * vessel cannot be newly deployed and is left out of the optimizer input; nothing stored that refers to
     * it changes ({@code docs/02-domain-model.md} section 2).
     *
     * @throws com.example.bpp.shared.NotFoundException when the vessel does not exist
     */
    void setActive(long id, boolean active);
}
