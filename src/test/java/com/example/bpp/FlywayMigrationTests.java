package com.example.bpp;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class FlywayMigrationTests {

    private static final List<String> BASELINE_TABLES = List.of(
            "job", "audit_log",
            "vessel", "trade", "port", "account", "fx_rate_set", "fx_rate", "fuel_price",
            "plan_version", "plan_line",
            "voyage", "voyage_estimate_line",
            "deployment_assignment",
            "actual_line", "period_close", "close_variance", "close_kpi",
            "load_batch", "stg_record", "feed_cursor");

    @Autowired
    JdbcClient jdbc;

    @Test
    void runsOnPostgres19() {
        int serverVersion = jdbc.sql("select current_setting('server_version_num')::int")
                .query(Integer.class)
                .single();

        assertThat(serverVersion / 10000).isEqualTo(19);
    }

    @Test
    void appliesTheBaselineMigration() {
        List<String> applied = jdbc.sql("""
                        select script from flyway_schema_history
                        where success and version is not null
                        order by installed_rank
                        """)
                .query(String.class)
                .list();

        assertThat(applied).containsExactly("V1__baseline.sql");
    }

    @Test
    void createsTheTwentyOneBaselineTables() {
        List<String> tables = jdbc.sql("""
                        select table_name from information_schema.tables
                        where table_schema = current_schema()
                          and table_type = 'BASE TABLE'
                          and table_name <> 'flyway_schema_history'
                        """)
                .query(String.class)
                .list();

        assertThat(tables).hasSize(21).containsExactlyInAnyOrderElementsOf(BASELINE_TABLES);
    }

    @Test
    void seedsTheTenAccounts() {
        long accounts = jdbc.sql("select count(*) from account").query(Long.class).single();

        assertThat(accounts).isEqualTo(10L);
    }
}
