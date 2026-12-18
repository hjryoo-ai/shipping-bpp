package com.example.bpp.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.performance.internal.persistence.VarianceRepository;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The performance check of {@code docs/06-testing.md} section 6: 200,000 actual lines (12 months x 20
 * trades) and a 12-month variance query with the application's statement. Prints the timings and the
 * {@code explain (analyze, buffers)} plans and writes them to {@code build/reports/performance/variance.txt}.
 *
 * <p>Off in the everyday build. Run it with
 * {@code BPP_PERF=true ./gradlew test --tests "*VariancePerformanceTests"}.
 */
@IntegrationTest
@EnabledIfEnvironmentVariable(named = "BPP_PERF", matches = "true")
class VariancePerformanceTests {

    private static final int ACTUAL_LINES = 200_000;
    private static final int RUNS = 5;

    @Autowired
    VarianceRepository repository;

    @Autowired
    JdbcClient jdbc;

    @Test
    void measuresTheTwelveMonthVarianceQuery() throws IOException {
        long version = data();
        List<String> report = new ArrayList<>();
        report.add("actual_line rows: " + jdbc.sql("select count(*) from actual_line").query(Long.class).single());
        report.add("plan_line rows: " + jdbc.sql("select count(*) from plan_line").query(Long.class).single());

        Period jan = Period.of(2027, 1);
        Period dec = Period.of(2027, 12);
        assertThat(repository.find(version, jan, dec, null)).hasSize(12 * 20 * 10);
        report.add("12 months, all trades: " + timings(() -> repository.find(version, jan, dec, null)));
        report.add("1 month, all trades: " + timings(() -> repository.find(version, jan, jan, null)));
        long trade = jdbc.sql("select id from trade where code = 'PERF-01'").query(Long.class).single();
        report.add("12 months, one trade: " + timings(() -> repository.find(version, jan, dec, trade)));

        report.add("");
        report.add("explain (analyze, buffers), 12 months, all trades:");
        report.addAll(explain(version, jan, dec, null));
        report.add("");
        report.add("explain (analyze, buffers), 1 month, all trades:");
        report.addAll(explain(version, jan, jan, null));

        report.forEach(System.out::println);
        Path out = Path.of("build/reports/performance/variance.txt");
        Files.createDirectories(out.getParent());
        Files.write(out, report);
    }

    /** Median and minimum of {@link #RUNS} runs after one warm-up, in milliseconds. */
    private static String timings(Runnable query) {
        query.run();
        List<Long> millis = new ArrayList<>();
        for (int i = 0; i < RUNS; i++) {
            long start = System.nanoTime();
            query.run();
            millis.add((System.nanoTime() - start) / 1_000_000);
        }
        List<Long> sorted = millis.stream().sorted().toList();
        return "median " + sorted.get(RUNS / 2) + " ms, min " + sorted.getFirst() + " ms, runs " + millis;
    }

    private List<String> explain(long version, Period from, Period to, Long tradeId) {
        return VarianceRepository.bind(jdbc.sql("explain (analyze, buffers) " + VarianceRepository.varianceSql(tradeId)),
                        version, from, to, tradeId)
                .query(String.class)
                .list();
    }

    /** 20 trades, KRW and EUR rates for 2027, a plan of 2,400 lines and 200,000 actual lines; returns the plan version. */
    private long data() {
        jdbc.sql("""
                insert into trade (code, name, origin_region, destination_region, round_voyage_days)
                select 'PERF-' || lpad(n::text, 2, '0'), 'Performance trade ' || n, 'KOREA', 'EUROPE', 60
                from generate_series(1, 20) n
                """).update();
        jdbc.sql("insert into fx_rate_set (code, description) values ('PERF-RATES', 'performance check')").update();
        jdbc.sql("""
                insert into fx_rate (fx_rate_set_id, period, currency, rate_to_usd)
                select s.id, make_date(2027, m, 1), c.currency, c.rate
                from fx_rate_set s, generate_series(1, 12) m,
                     (values ('KRW', 0.00070000), ('EUR', 1.10000000)) as c (currency, rate)
                where s.code = 'PERF-RATES'
                """).update();
        jdbc.sql("""
                insert into plan_version (code, type, fiscal_year, status, fx_rate_set_id, created_by)
                select 'PERF-PLAN', 'BUDGET', 2027, 'DRAFT', id, 'perf' from fx_rate_set where code = 'PERF-RATES'
                """).update();
        long version = jdbc.sql("select id from plan_version where code = 'PERF-PLAN'").query(Long.class).single();
        jdbc.sql("""
                insert into plan_line (plan_version_id, period, trade_id, account_id, value, currency, updated_by)
                select :version, make_date(2027, m, 1), t.id, a.id, 1000 + m * 10 + a.sort_order,
                       case when a.unit = 'MONEY' then 'USD' end, 'perf'
                from generate_series(1, 12) m, trade t, account a
                where t.code like 'PERF-%'
                """).param("version", version).update();
        // Line g goes to month g % 12, trade (g / 12) % 20, account (g / 240) % 10: about 83 lines per
        // (month, trade, account). Money lines rotate through USD, KRW and EUR.
        jdbc.sql("""
                with t as (select id, row_number() over (order by code) - 1 as k from trade where code like 'PERF-%'),
                     a as (select id, unit, row_number() over (order by sort_order) - 1 as k from account)
                insert into actual_line (period, trade_id, account_id, value, currency,
                                         source_system, source_key, source_updated_at, load_batch_id)
                select make_date(2027, (g % 12)::int + 1, 1), t.id, a.id,
                       case when a.unit = 'MONEY' and g % 3 = 1 then 1000000 + g else 100 + g % 1000 end,
                       case when a.unit <> 'MONEY' then null when g % 3 = 0 then 'USD' when g % 3 = 1 then 'KRW' else 'EUR' end,
                       'PERF', 'perf-' || g, timestamptz '2027-02-02 00:00:00+00', 1
                from generate_series(0, :lines - 1) g
                join t on t.k = (g / 12) % 20
                join a on a.k = (g / 240) % 10
                """).param("lines", ACTUAL_LINES).update();
        jdbc.sql("analyze actual_line").update();
        jdbc.sql("analyze plan_line").update();
        jdbc.sql("analyze fx_rate").update();
        return version;
    }
}
