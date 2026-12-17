package com.example.bpp.platform;

import java.util.Map;

/**
 * Writes {@code audit_log}. Joins the caller's transaction, so the entry commits or rolls back with
 * the change it describes (for example a plan version confirmation, INV-P7). The time comes from the
 * application {@link java.time.Clock}.
 */
public interface AuditLog {

    /**
     * @param actor the JWT {@code sub} of the user, or a system name for scheduled work
     * @param action what happened, upper snake case, for example {@code PLAN_VERSION_CONFIRMED}
     * @param entityType the affected entity, for example {@code plan_version}
     * @param entityId its identifier as text
     * @param detail extra facts, stored as JSON; JSON-serializable values, {@code Map.of()} for none
     */
    void record(String actor, String action, String entityType, String entityId, Map<String, ?> detail);
}
