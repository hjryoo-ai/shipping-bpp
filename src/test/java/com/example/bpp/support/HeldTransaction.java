package com.example.bpp.support;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs work in a transaction on another thread and keeps that transaction open, with every lock it took,
 * until {@link #commit()}. For race tests: hold the first operation, start the competing one, wait until
 * it blocks ({@link LockWaits}), then commit the first.
 *
 * <pre>
 * try (HeldTransaction confirmation = HeldTransaction.start(transactionManager, () -&gt; versions.confirm(id, "a"))) {
 *     Future&lt;MvcResult&gt; change = executor.submit(() -&gt; mvc.perform(...).andReturn());
 *     LockWaits.awaitLockWait(jdbc, "plan_version");
 *     confirmation.commit();
 *     ...
 * }
 * </pre>
 *
 * <p>{@link #close()} rolls the transaction back if it was not committed, so a failed assertion never
 * leaves a lock behind for the next test.
 */
public final class HeldTransaction implements AutoCloseable {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final CountDownLatch held = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Future<Object> outcome;
    private volatile boolean rollback;

    private HeldTransaction(PlatformTransactionManager transactionManager, Supplier<?> work) {
        outcome = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
            Object result = work.get();
            held.countDown();
            awaitRelease();
            if (rollback) {
                status.setRollbackOnly();
            }
            return result;
        }));
    }

    /**
     * Runs {@code work} in a new transaction and returns once it has finished, with the transaction still open.
     *
     * @throws AssertionError when the work fails or does not finish in time
     */
    public static HeldTransaction start(PlatformTransactionManager transactionManager, Supplier<?> work) {
        HeldTransaction transaction = new HeldTransaction(transactionManager, work);
        try {
            transaction.awaitHeld();
        } catch (RuntimeException | Error e) {
            transaction.close();
            throw e;
        }
        return transaction;
    }

    /** Commits the held transaction and returns what the work returned. */
    public Object commit() throws Exception {
        release.countDown();
        try {
            return outcome.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new AssertionError("The held transaction failed to commit", e.getCause());
        }
    }

    /** Rolls back if not committed yet, and waits for the thread to end. */
    @Override
    public void close() {
        if (release.getCount() > 0) {
            rollback = true;
            release.countDown();
        }
        try {
            outcome.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ignored) {
            // Already reported by start or commit, or the test failed before; nothing is held any more.
        } finally {
            executor.shutdownNow();
        }
    }

    private void awaitHeld() {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        try {
            while (!held.await(10, TimeUnit.MILLISECONDS)) {
                if (outcome.isDone()) {
                    try {
                        outcome.get();
                    } catch (ExecutionException e) {
                        throw new AssertionError("The work of the held transaction failed", e.getCause());
                    }
                    throw new AssertionError("The held transaction ended before it was released");
                }
                if (System.nanoTime() - deadline >= 0) {
                    throw new AssertionError("The work of the held transaction did not finish within " + TIMEOUT);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private void awaitRelease() {
        try {
            if (!release.await(TIMEOUT.toMillis() * 3, TimeUnit.MILLISECONDS)) {
                rollback = true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            rollback = true;
        }
    }
}
