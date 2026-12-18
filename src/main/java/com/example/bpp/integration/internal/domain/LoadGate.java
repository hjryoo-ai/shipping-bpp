package com.example.bpp.integration.internal.domain;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;

/**
 * INV-L2 at submission: at most one queued or running load per (source, feed) in this process. A
 * claim is taken before the job row is written and released when the job body ends, so a job that
 * has not started yet ({@code QUEUED}) still holds it. One instance is assumed
 * ({@code docs/05-integration-batch.md} section 4).
 */
@Component
class LoadGate {

    record Key(SourceSystem source, Feed feed) {}

    /** What one load holds. {@link #jobId()} is set once the job exists. */
    static final class Claim {

        private final List<Key> keys;
        private volatile UUID jobId;

        private Claim(List<Key> keys) {
            this.keys = List.copyOf(keys);
        }

        List<Key> keys() {
            return keys;
        }

        UUID jobId() {
            return jobId;
        }

        void attach(UUID id) {
            this.jobId = id;
        }
    }

    private final Map<Key, Claim> held = new HashMap<>();

    /**
     * Takes every key or none.
     *
     * @param finished tells whether a job is over; a claim whose job is over was never released (its job
     *     could not start) and is taken over
     * @return the claim, or empty when a key is held by an unfinished load
     */
    synchronized Optional<Claim> tryClaim(Collection<Key> keys, Predicate<UUID> finished) {
        for (Key key : keys) {
            Claim existing = held.get(key);
            if (existing != null && (existing.jobId() == null || !finished.test(existing.jobId()))) {
                return Optional.empty();
            }
        }
        for (Key key : keys) {
            Claim stale = held.get(key);
            if (stale != null) {
                release(stale);
            }
        }
        Claim claim = new Claim(List.copyOf(keys));
        for (Key key : keys) {
            held.put(key, claim);
        }
        return Optional.of(claim);
    }

    /** Releases the keys this claim still holds. Safe to call more than once. */
    synchronized void release(Claim claim) {
        for (Key key : claim.keys()) {
            held.remove(key, claim);
        }
    }

    synchronized boolean isHeld(Key key) {
        return held.containsKey(key);
    }
}
