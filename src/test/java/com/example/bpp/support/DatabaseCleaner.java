package com.example.bpp.support;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Empties every table except {@code flyway_schema_history} and {@code account} (the ten fixed
 * accounts) with {@code TRUNCATE ... RESTART IDENTITY CASCADE}. TRUNCATE does not fire the row
 * triggers that protect confirmed plan versions, so nothing is disabled or bypassed in the schema.
 * Test use only.
 */
public final class DatabaseCleaner {

    private static final Set<String> KEPT = Set.of("flyway_schema_history", "account");

    private final JdbcClient jdbc;

    DatabaseCleaner(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void truncateBusinessTables() {
        List<String> tables = jdbc.sql("""
                        select table_name from information_schema.tables
                        where table_schema = current_schema() and table_type = 'BASE TABLE'
                        order by table_name
                        """)
                .query(String.class)
                .list()
                .stream()
                .filter(table -> !KEPT.contains(table))
                .toList();
        if (tables.isEmpty()) {
            return;
        }
        String names = tables.stream().map(table -> '"' + table.replace("\"", "\"\"") + '"')
                .collect(Collectors.joining(", "));
        jdbc.sql("truncate table " + names + " restart identity cascade").update();
    }
}
