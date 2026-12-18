package com.example.bpp.masterdata;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Ports, looked up by UN/LOCODE (voyage records name their ports that way). Ports are registered with
 * {@link #create(NewPort)} ({@code POST /ports}); loading voyages never creates one
 * ({@code docs/05-integration-batch.md} section 4). Every method joins the caller's transaction when there
 * is one.
 */
public interface Ports {

    /** All ports ordered by UN/LOCODE. */
    List<PortView> list();

    Optional<PortView> findById(long id);

    Optional<PortView> findByUnlocode(String unlocode);

    /** The ports with these ids, in no particular order; unknown ids are left out. One query. */
    List<PortView> findByIds(Collection<Long> ids);

    /**
     * Creates a port.
     *
     * @throws com.example.bpp.shared.ValidationFailedException at {@code unlocode} when a port with that
     *     UN/LOCODE exists or the code is not two letters and three letters or digits, or at {@code name}
     *     when it is blank or longer than 100 characters
     */
    PortView create(NewPort port);
}
