package com.example.bpp.masterdata;

import java.util.Optional;

/**
 * Ports, looked up by UN/LOCODE (voyage records name their ports that way). Read only: how ports are
 * created is decided in milestone M3. Every method joins the caller's transaction when there is one.
 */
public interface Ports {

    Optional<PortView> findById(long id);

    Optional<PortView> findByUnlocode(String unlocode);
}
