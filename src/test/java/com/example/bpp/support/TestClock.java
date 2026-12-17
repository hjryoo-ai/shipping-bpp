package com.example.bpp.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A fixed clock the test can move. Starts at {@link #DEFAULT_INSTANT} and is reset before each
 * {@link IntegrationTest}. Thread-safe, so job bodies on other threads see the same time.
 */
public final class TestClock extends Clock {

    public static final Instant DEFAULT_INSTANT = Instant.parse("2027-02-03T01:00:00Z");

    private final AtomicReference<Instant> now = new AtomicReference<>(DEFAULT_INSTANT);

    public void set(Instant instant) {
        now.set(instant);
    }

    public void advance(Duration duration) {
        now.updateAndGet(current -> current.plus(duration));
    }

    public void reset() {
        now.set(DEFAULT_INSTANT);
    }

    @Override
    public Instant instant() {
        return now.get();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    /** The zone is always UTC; a clock in another zone is a fixed copy. */
    @Override
    public Clock withZone(ZoneId zone) {
        return Clock.fixed(instant(), zone);
    }
}
