package com.example.bpp.platform.internal.domain;

import com.example.bpp.platform.Savepoints;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.support.SQLExceptionTranslator;
import org.springframework.jdbc.support.SQLStateSQLExceptionTranslator;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * JDBC savepoints on the connection bound to the current transaction. {@code JpaTransactionManager}
 * cannot do {@code PROPAGATION_NESTED} with Hibernate ({@code HibernateJpaDialect} has no savepoint
 * manager), so the savepoint is set on the connection directly. The work uses the same connection:
 * {@code JdbcClient} and Hibernate both take the connection holder the transaction manager bound to
 * the data source.
 */
@Component
class JdbcSavepoints implements Savepoints {

    private final DataSource dataSource;
    private final EntityManagerFactory entityManagerFactory;
    private final TransactionTemplate standalone;
    private final SQLExceptionTranslator translator = new SQLStateSQLExceptionTranslator();

    JdbcSavepoints(DataSource dataSource, EntityManagerFactory entityManagerFactory,
            PlatformTransactionManager transactionManager) {
        this.dataSource = dataSource;
        this.entityManagerFactory = entityManagerFactory;
        this.standalone = new TransactionTemplate(transactionManager);
    }

    @Override
    public <T> T run(Supplier<T> work) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return standalone.execute(status -> work.get());
        }
        flushPendingEntityChanges();
        Connection connection = boundConnection();
        Savepoint savepoint = call("set savepoint", connection::setSavepoint);
        T result;
        try {
            result = work.get();
        } catch (RuntimeException | Error e) {
            try {
                connection.rollback(savepoint);
            } catch (SQLException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            throw e;
        }
        call("release savepoint", () -> {
            connection.releaseSavepoint(savepoint);
            return null;
        });
        return result;
    }

    /** Everything the caller changed through JPA reaches the database before the savepoint. */
    private void flushPendingEntityChanges() {
        EntityManager entityManager = EntityManagerFactoryUtils.getTransactionalEntityManager(entityManagerFactory);
        if (entityManager != null) {
            entityManager.flush();
        }
    }

    private Connection boundConnection() {
        if (TransactionSynchronizationManager.getResource(dataSource) instanceof ConnectionHolder holder) {
            return holder.getConnection();
        }
        throw new IllegalStateException("The current transaction has no JDBC connection bound to the data source");
    }

    private <R> R call(String task, SqlCall<R> call) {
        try {
            return call.run();
        } catch (SQLException e) {
            var translated = translator.translate(task, null, e);
            throw translated != null ? translated : new IllegalStateException(task + " failed", e);
        }
    }

    @FunctionalInterface
    private interface SqlCall<R> {
        R run() throws SQLException;
    }
}
