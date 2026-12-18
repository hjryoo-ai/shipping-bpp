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

    private static final List<String> BATCH_TABLES = List.of(
            "batch_job_instance", "batch_job_execution", "batch_job_execution_params",
            "batch_job_execution_context", "batch_step_execution", "batch_step_execution_context");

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
    void appliesTheMigrationsInOrder() {
        List<String> applied = jdbc.sql("""
                        select script from flyway_schema_history
                        where success and version is not null
                        order by installed_rank
                        """)
                .query(String.class)
                .list();

        assertThat(applied).containsExactly(
                "V1__baseline.sql", "V2__spring_batch_metadata.sql", "V3__load_batch_single_active.sql",
                "V4__deployment_assignment_guard.sql", "V5__plan_line_guard_old_version.sql");
    }

    /** V1 guards plan versions and their lines (INV-P1); V4 guards the deployment plan (INV-D2). */
    @Test
    void createsTheConfirmedVersionGuards() {
        List<String> triggers = jdbc.sql("""
                        select event_object_table || ' ' || trigger_name || ' ' || action_timing || ' '
                               || string_agg(event_manipulation, ',' order by event_manipulation)
                        from information_schema.triggers
                        where trigger_schema = current_schema() and trigger_name like 'trg\\_%\\_guard'
                        group by event_object_table, trigger_name, action_timing
                        order by trigger_name
                        """)
                .query(String.class)
                .list();

        assertThat(triggers).containsExactly(
                "deployment_assignment trg_deployment_assignment_guard BEFORE DELETE,INSERT,UPDATE",
                "plan_line trg_plan_line_guard BEFORE DELETE,INSERT,UPDATE",
                "plan_version trg_plan_version_guard BEFORE DELETE,UPDATE");
    }

    @Test
    void createsTheTwentyOneBaselineTables() {
        List<String> tables = tables();

        assertThat(tables).containsAll(BASELINE_TABLES);
        assertThat(BASELINE_TABLES).hasSize(21);
    }

    /** V2 is the Spring Batch schema for PostgreSQL, copied unchanged from spring-batch-core. */
    @Test
    void createsTheSpringBatchMetadataTables() {
        assertThat(tables()).containsAll(BATCH_TABLES);
        assertThat(tables()).hasSize(BASELINE_TABLES.size() + BATCH_TABLES.size());
    }

    @Test
    void v2IsTheSchemaShippedInSpringBatchCore() throws Exception {
        String shipped;
        try (var in = org.springframework.batch.core.job.Job.class
                .getResourceAsStream("/org/springframework/batch/core/schema-postgresql.sql")) {
            assertThat(in).as("schema-postgresql.sql in spring-batch-core").isNotNull();
            shipped = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String migration;
        try (var in = getClass().getResourceAsStream("/db/migration/V2__spring_batch_metadata.sql")) {
            migration = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }

        assertThat(migration).isEqualTo(shipped);
    }

    private List<String> tables() {
        return jdbc.sql("""
                        select table_name from information_schema.tables
                        where table_schema = current_schema()
                          and table_type = 'BASE TABLE'
                          and table_name <> 'flyway_schema_history'
                        """)
                .query(String.class)
                .list();
    }

    @Test
    void seedsTheTenAccounts() {
        long accounts = jdbc.sql("select count(*) from account").query(Long.class).single();

        assertThat(accounts).isEqualTo(10L);
    }
}
