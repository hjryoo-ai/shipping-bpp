package com.example.bpp.performance.internal.domain;

import java.sql.SQLException;
import org.springframework.dao.DataIntegrityViolationException;

/** Recognizes the PostgreSQL errors that actual ingestion turns into a rejection. */
final class SqlStates {

    static final String FOREIGN_KEY_VIOLATION = "23503";
    static final String UNIQUE_VIOLATION = "23505";

    private SqlStates() {}

    /** True when a cause is an {@link SQLException} with this state and, if given, mentions the constraint. */
    static boolean is(DataIntegrityViolationException e, String sqlState, String constraint) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sqlState.equals(sql.getSQLState())
                    && (constraint == null || (sql.getMessage() != null && sql.getMessage().contains(constraint)))) {
                return true;
            }
        }
        return false;
    }
}
