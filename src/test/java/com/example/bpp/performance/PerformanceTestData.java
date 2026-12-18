package com.example.bpp.performance;

import java.math.BigDecimal;
import java.sql.Types;
import javax.sql.DataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * Test data for variance and KPIs: the golden dataset of {@code docs/06-testing.md} section 3 and single
 * lines added with SQL around it.
 */
public final class PerformanceTestData {

    private final JdbcClient jdbc;
    private final DataSource dataSource;

    public PerformanceTestData(JdbcClient jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
    }

    /** Loads {@code fixtures/golden-2027-01.sql}; returns the id of {@code FY2027-BUDGET-V1}. */
    public long golden() {
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/golden-2027-01.sql")).execute(dataSource);
        return jdbc.sql("select id from plan_version where code = 'FY2027-BUDGET-V1'").query(Long.class).single();
    }

    public long fxRateSetOf(long planVersionId) {
        return jdbc.sql("select fx_rate_set_id from plan_version where id = :id").param("id", planVersionId)
                .query(Long.class).single();
    }

    /** A plan line of the version; {@code month} is {@code yyyy-MM}. */
    public void planLine(long planVersionId, String month, String trade, String account, String value, String currency) {
        jdbc.sql("""
                        insert into plan_line (plan_version_id, period, trade_id, account_id, value, currency, updated_by)
                        select :versionId, cast(:period as date), t.id, a.id, :value, :currency, 'fixture'
                        from trade t, account a
                        where t.code = :trade and a.code = :account
                        """)
                .param("versionId", planVersionId)
                .param("period", month + "-01")
                .param("trade", trade)
                .param("account", account)
                .param("value", new BigDecimal(value))
                .param("currency", currency, Types.VARCHAR)
                .update();
    }

    /** An actual line with its own source key; {@code voyageNo} may be {@code null}. */
    public void actualLine(String sourceKey, String month, String trade, String account, String value, String currency,
            String voyageNo) {
        jdbc.sql("""
                        insert into actual_line (period, trade_id, voyage_id, account_id, value, currency,
                                                 source_system, source_key, source_updated_at, load_batch_id)
                        select cast(:period as date), t.id, (select v.id from voyage v where v.voyage_no = :voyageNo),
                               a.id, :value, :currency, 'FINANCE', :sourceKey, timestamptz '2027-02-02 00:00:00+00', 1
                        from trade t, account a
                        where t.code = :trade and a.code = :account
                        """)
                .param("period", month + "-01")
                .param("trade", trade)
                .param("voyageNo", voyageNo, Types.VARCHAR)
                .param("account", account)
                .param("value", new BigDecimal(value))
                .param("currency", currency, Types.VARCHAR)
                .param("sourceKey", sourceKey)
                .update();
    }

    /** An FX rate in a set; {@code month} is {@code yyyy-MM}. */
    public void rate(long fxRateSetId, String month, String currency, String rate) {
        jdbc.sql("""
                        insert into fx_rate (fx_rate_set_id, period, currency, rate_to_usd)
                        values (:setId, cast(:period as date), :currency, :rate)
                        """)
                .param("setId", fxRateSetId)
                .param("period", month + "-01")
                .param("currency", currency)
                .param("rate", new BigDecimal(rate))
                .update();
    }
}
