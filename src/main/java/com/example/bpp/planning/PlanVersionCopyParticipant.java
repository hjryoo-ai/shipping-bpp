package com.example.bpp.planning;

/**
 * A module that keeps data per plan version and copies it when a version is copied (INV-P8). The
 * planning module cannot depend on such modules, so they implement this port and planning calls every
 * implementation ({@code docs/01-architecture.md} section 3). The deployment module copies the
 * deployment plan this way.
 *
 * <p>Called by {@link PlanVersions#create} after the base version's lines are copied, in the same
 * read-write transaction: an exception rolls the whole creation back.
 */
public interface PlanVersionCopyParticipant {

    /**
     * Copies everything this module keeps for {@code fromVersionId} to the new {@code DRAFT} version
     * {@code toVersionId}. The base version may be {@code CONFIRMED}; it is only read.
     *
     * @param actor the JWT {@code sub} of the user who copies
     */
    void copyVersion(long fromVersionId, long toVersionId, String actor);
}
