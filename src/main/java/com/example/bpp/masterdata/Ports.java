package com.example.bpp.masterdata;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Ports, looked up by UN/LOCODE (voyage records name their ports that way). Read only: the API has no
 * way to create ports; they are inserted with SQL before operation ({@code docs/05-integration-batch.md}
 * section 4). Every method joins the caller's transaction when there is one.
 */
public interface Ports {

    Optional<PortView> findById(long id);

    Optional<PortView> findByUnlocode(String unlocode);

    /** The ports with these ids, in no particular order; unknown ids are left out. One query. */
    List<PortView> findByIds(Collection<Long> ids);
}
