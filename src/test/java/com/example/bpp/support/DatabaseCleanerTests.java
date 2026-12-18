package com.example.bpp.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class DatabaseCleanerTests {

    @Autowired
    DatabaseCleaner cleaner;

    @Autowired
    JdbcClient jdbc;

    @Test
    void removesAConfirmedPlanVersionThatDeleteCannotRemove() {
        jdbc.sql("insert into fx_rate_set (code) values ('FY2027-BUDGET')").update();
        jdbc.sql("insert into trade (code, name, origin_region, destination_region) values ('KR-EU', 'Korea-Europe', 'KR', 'EU')")
                .update();
        jdbc.sql("""
                        insert into plan_version (code, type, fiscal_year, status, fx_rate_set_id, created_by)
                        values ('FY2027-BUDGET-V1', 'BUDGET', 2027, 'DRAFT', 1, 'alice')
                        """)
                .update();
        jdbc.sql("""
                        insert into plan_line (plan_version_id, period, trade_id, account_id, value, updated_by)
                        values (1, date '2027-01-01', 1, (select id from account where code = 'VOL_CEU'), 12000, 'alice')
                        """)
                .update();
        jdbc.sql("update plan_version set status = 'CONFIRMED', confirmed_by = 'alice', confirmed_at = now() where id = 1")
                .update();
        assertThatThrownBy(() -> jdbc.sql("delete from plan_version").update())
                .isInstanceOf(DataIntegrityViolationException.class);

        cleaner.truncateBusinessTables();

        assertThat(count("plan_version")).isZero();
        assertThat(count("plan_line")).isZero();
        assertThat(count("trade")).isZero();
        assertThat(count("account")).isEqualTo(10);
        assertThat(count("flyway_schema_history")).isPositive();
        jdbc.sql("insert into fx_rate_set (code) values ('NEXT')").update();
        assertThat(jdbc.sql("select id from fx_rate_set").query(Long.class).single())
                .as("identity restarted")
                .isEqualTo(1L);
    }

    @Test
    void emptiesTheSpringBatchMetadataTablesToo() {
        jdbc.sql("insert into batch_job_instance (job_instance_id, version, job_name, job_key) values (1, 0, 'loadJob', 'k')")
                .update();
        jdbc.sql("""
                        insert into batch_job_execution (job_execution_id, version, job_instance_id, create_time, status)
                        values (1, 0, 1, now(), 'COMPLETED')
                        """)
                .update();

        cleaner.truncateBusinessTables();

        assertThat(count("batch_job_instance")).isZero();
        assertThat(count("batch_job_execution")).isZero();
    }

    private long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }
}
