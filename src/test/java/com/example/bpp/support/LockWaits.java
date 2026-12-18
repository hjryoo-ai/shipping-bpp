package com.example.bpp.support;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Waits until another database session is blocked on a lock, read from {@code pg_stat_activity}. A
 * race test holds a lock (or an uncommitted change) on its own connection, starts the competing call,
 * waits here until that call really waits for the lock, and only then lets the first one go. No fixed
 * sleep decides the order.
 */
public final class LockWaits {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);
    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(10);

    private LockWaits() {}

    /**
     * Returns once a session of this database other than the caller's waits for a lock while running a
     * statement that contains {@code statementFragment} (case ignored).
     *
     * @throws AssertionError when no such session appears within {@link #DEFAULT_TIMEOUT}
     */
    public static void awaitLockWait(JdbcClient jdbc, String statementFragment) {
        long deadline = System.nanoTime() + DEFAULT_TIMEOUT.toNanos();
        while (true) {
            long waiting = jdbc.sql("""
                            select count(*) from pg_stat_activity
                            where datname = current_database() and wait_event_type = 'Lock'
                              and pid <> pg_backend_pid() and query ilike '%' || :fragment || '%'
                            """)
                    .param("fragment", statementFragment)
                    .query(Long.class)
                    .single();
            if (waiting > 0) {
                return;
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError(
                        "No statement containing '" + statementFragment + "' waited for a lock within " + DEFAULT_TIMEOUT);
            }
            LockSupport.parkNanos(POLL_NANOS);
        }
    }
}
