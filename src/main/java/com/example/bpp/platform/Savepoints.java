package com.example.bpp.platform;

import java.util.function.Supplier;

/**
 * Runs one unit of work so that its failure cannot spoil the caller's transaction.
 *
 * <p>Inside a transaction, the work runs in a JDBC savepoint of that transaction. When the work throws,
 * the savepoint is rolled back and the exception rethrown; the caller's transaction stays usable and
 * is not marked rollback-only. PostgreSQL aborts the whole transaction after one failed statement, so
 * this is what lets a load chunk apply record after record even when one of them hits a database
 * error ({@code docs/01-architecture.md} section 6). Without a transaction, the work runs in a new one.
 *
 * <p>Write with {@code JdbcClient} inside the work. A rolled-back savepoint does not undo changes to
 * JPA entities in the persistence context. Pending entity changes of the caller are flushed before the
 * savepoint is set. Do not call this from inside a {@code @Transactional} method that participates in
 * the caller's transaction if the exception may leave that method: Spring then marks the whole
 * transaction rollback-only.
 */
public interface Savepoints {

    /**
     * @return what the work returns
     * @throws RuntimeException whatever the work throws, after the savepoint was rolled back
     */
    <T> T run(Supplier<T> work);
}
