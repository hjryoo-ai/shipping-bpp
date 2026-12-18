package com.example.bpp.performance.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.performance.PerformanceTestData;
import com.example.bpp.performance.internal.persistence.VarianceRepository.MissingRate;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The repository statement returns what {@code docs/sql/variance.sql} returns: the reference file is run
 * as it is, on the golden data plus lines that reach the other cases (a second month, an actual-only
 * account, a missing rate, a month outside the range).
 */
@IntegrationTest
class VarianceSqlTests {

    @Autowired
    VarianceRepository repository;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    long version;

    @BeforeEach
    void data() {
        PerformanceTestData data = new PerformanceTestData(jdbc, dataSource);
        version = data.golden();
        data.planLine(version, "2027-02", "KR-NA", "COST_PORT", "1000", "EUR");
        data.planLine(version, "2027-02", "KR-EU", "VOL_CEU", "100.5", null);
        data.actualLine("x-feb-1", "2027-02", "KR-EU", "REV_OTHER", "250.10", "USD", null);
        data.actualLine("x-feb-2", "2027-02", "KR-EU", "VOL_CEU", "99.25", null, null);
        data.actualLine("x-feb-3", "2027-02", "KR-NA", "COST_PORT", "-30000", "KRW", null);
        data.actualLine("x-dec-1", "2026-12", "KR-EU", "VOL_CEU", "7", null, null);
        data.rate(data.fxRateSetOf(version), "2027-02", "KRW", "0.00071");
    }

    @Test
    void returnsTheRowsOfTheReferenceSql() throws IOException {
        List<String> reference = reference(Period.of(2027, 1), Period.of(2027, 3));

        assertThat(reference).hasSize(20);
        assertThat(repositoryRows(Period.of(2027, 1), Period.of(2027, 3), null)).isEqualTo(reference);
        assertThat(repositoryRows(Period.of(2027, 2), Period.of(2027, 2), null))
                .isEqualTo(reference(Period.of(2027, 2), Period.of(2027, 2)))
                .containsExactly(
                        "2027-02 KR-EU VOL_CEU VOLUME - 100.5000 99.2500 -1.2500 -1.24 0",
                        "2027-02 KR-EU REV_OTHER REVENUE - 0 250.1000 250.1000 null 0",
                        "2027-02 KR-NA COST_PORT COST VOYAGE 0 -21.30 -21.30 null 1");
    }

    @Test
    void theTradeFilterKeepsTheRowsOfThatTrade() throws IOException {
        long euId = jdbc.sql("select id from trade where code = 'KR-EU'").query(Long.class).single();
        List<String> reference = reference(Period.of(2027, 1), Period.of(2027, 2)).stream()
                .filter(row -> row.split(" ")[1].equals("KR-EU"))
                .toList();

        assertThat(repositoryRows(Period.of(2027, 1), Period.of(2027, 2), euId)).isEqualTo(reference).hasSize(11);
    }

    @Test
    void listsTheMonthsAndCurrenciesWithoutRate() {
        assertThat(repository.findMissingRates(version, Period.of(2027, 1), Period.of(2027, 2), null))
                .containsExactly(new MissingRate(Period.of(2027, 2), "EUR"));
        assertThat(repository.findMissingRates(version, Period.of(2027, 1), Period.of(2027, 1), null)).isEmpty();
        long euId = jdbc.sql("select id from trade where code = 'KR-EU'").query(Long.class).single();
        assertThat(repository.findMissingRates(version, Period.of(2027, 1), Period.of(2027, 2), euId)).isEmpty();
    }

    private List<String> repositoryRows(Period from, Period to, Long tradeId) {
        return repository.find(version, from, to, tradeId).stream()
                .map(row -> {
                    String[] reference = jdbc.sql("select type, coalesce(cost_class, '-') from account where code = :code")
                            .param("code", row.accountCode())
                            .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)})
                            .single();
                    return String.join(" ", row.period().toString(), row.tradeCode(), row.accountCode(), reference[0],
                            reference[1], plain(row.planValue()), plain(row.actualValue()), plain(row.variance()),
                            plain(row.variancePct()), Long.toString(row.missingFx()));
                })
                .toList();
    }

    private List<String> reference(Period from, Period to) throws IOException {
        String sql;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("contract/sql/variance.sql")) {
            assertThat(in).as("contract/sql/variance.sql on the test classpath").isNotNull();
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        return jdbc.sql(sql)
                .param("planVersionId", version)
                .param("fromPeriod", from.firstDay())
                .param("toPeriod", to.firstDay())
                .query(VarianceSqlTests::referenceRow)
                .list();
    }

    private static String referenceRow(ResultSet rs, int rowNum) throws SQLException {
        return String.join(" ", rs.getString("period").substring(0, 7), rs.getString("trade_code"),
                rs.getString("account_code"), rs.getString("account_type"),
                rs.getString("cost_class") == null ? "-" : rs.getString("cost_class"),
                plain(rs.getBigDecimal("plan_value")), plain(rs.getBigDecimal("actual_value")),
                plain(rs.getBigDecimal("variance")), plain(rs.getBigDecimal("variance_pct")),
                Long.toString(rs.getLong("missing_fx")));
    }

    private static String plain(BigDecimal value) {
        return value == null ? "null" : value.toPlainString();
    }
}
