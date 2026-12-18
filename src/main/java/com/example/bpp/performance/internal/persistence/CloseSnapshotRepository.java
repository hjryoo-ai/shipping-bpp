package com.example.bpp.performance.internal.persistence;

import com.example.bpp.performance.internal.persistence.VarianceRepository.VarianceRow;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL for the close snapshot, {@code close_variance} and {@code close_kpi} (INV-C7). Reads join
 * {@code trade} and {@code account} only, as the variance read model does. Joins the caller's transaction.
 */
@Repository
public class CloseSnapshotRepository {

    /**
     * The variance and its percentage are computed again from the frozen plan and actual values with the
     * expressions of {@code docs/sql/variance.sql}, so a closed month reads as it did before the close.
     */
    private static final String VARIANCE = """
            select cv.period,
                   cv.trade_id,
                   t.code                                   as trade_code,
                   a.code                                   as account_code,
                   cv.plan_value,
                   cv.actual_value,
                   cv.actual_value - cv.plan_value          as variance,
                   case
                       when cv.plan_value = 0 then null
                       else round((cv.actual_value - cv.plan_value) / abs(cv.plan_value) * 100, 2)
                   end                                      as variance_pct
            from close_variance cv
            join trade t on t.id = cv.trade_id
            join account a on a.id = cv.account_id
            where cv.plan_version_id = :planVersionId
              and cv.period between :fromPeriod and :toPeriod%s
            order by cv.period, t.code, a.sort_order
            """;

    private static final String KPI = """
            select ck.period, ck.trade_id, t.code as trade_code, ck.kpi_code, ck.plan_value, ck.actual_value
            from close_kpi ck
            left join trade t on t.id = ck.trade_id
            where ck.plan_version_id = :planVersionId
              and ck.period between :fromPeriod and :toPeriod
              and %s
            order by ck.period
            """;

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate named;

    CloseSnapshotRepository(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /** One batched insert into {@code close_variance}. */
    public void insertVariance(Period period, long planVersionId, List<FrozenVariance> rows) {
        if (rows.isEmpty()) {
            return;
        }
        SqlParameterSource[] params = rows.stream()
                .map(row -> new MapSqlParameterSource()
                        .addValue("period", period.firstDay())
                        .addValue("planVersionId", planVersionId)
                        .addValue("tradeId", row.tradeId())
                        .addValue("accountId", row.accountId())
                        .addValue("planValue", row.planValue())
                        .addValue("actualValue", row.actualValue()))
                .toArray(SqlParameterSource[]::new);
        named.batchUpdate("""
                insert into close_variance (period, plan_version_id, trade_id, account_id, plan_value, actual_value)
                values (:period, :planVersionId, :tradeId, :accountId, :planValue, :actualValue)
                """, params);
    }

    /** One batched insert into {@code close_kpi}. */
    public void insertKpis(Period period, long planVersionId, List<FrozenKpi> rows) {
        if (rows.isEmpty()) {
            return;
        }
        SqlParameterSource[] params = rows.stream()
                .map(row -> new MapSqlParameterSource()
                        .addValue("period", period.firstDay())
                        .addValue("planVersionId", planVersionId)
                        .addValue("tradeId", row.tradeId(), Types.BIGINT)
                        .addValue("kpiCode", row.kpiCode())
                        .addValue("planValue", row.planValue(), Types.NUMERIC)
                        .addValue("actualValue", row.actualValue(), Types.NUMERIC))
                .toArray(SqlParameterSource[]::new);
        named.batchUpdate("""
                insert into close_kpi (period, plan_version_id, trade_id, kpi_code, plan_value, actual_value)
                values (:period, :planVersionId, :tradeId, :kpiCode, :planValue, :actualValue)
                """, params);
    }

    /**
     * Frozen variance rows ordered by month, trade code and account sort order, shaped like the live read
     * model ({@code missingFx} is always 0).
     *
     * @param tradeId only this trade; {@code null} for all
     */
    public List<VarianceRow> findVariance(long planVersionId, Period from, Period to, Long tradeId) {
        JdbcClient.StatementSpec statement = jdbc.sql(VARIANCE.formatted(tradeId == null ? "" : "\n  and cv.trade_id = :tradeId"))
                .param("planVersionId", planVersionId)
                .param("fromPeriod", from.firstDay())
                .param("toPeriod", to.firstDay());
        if (tradeId != null) {
            statement = statement.param("tradeId", tradeId);
        }
        return statement.query((rs, rowNum) -> new VarianceRow(
                        period(rs),
                        rs.getLong("trade_id"),
                        rs.getString("trade_code"),
                        rs.getString("account_code"),
                        rs.getBigDecimal("plan_value"),
                        rs.getBigDecimal("actual_value"),
                        rs.getBigDecimal("variance"),
                        rs.getBigDecimal("variance_pct"),
                        0))
                .list();
    }

    /**
     * Frozen KPI rows ordered by month; the caller orders the KPIs of a month.
     *
     * @param tradeId the rows of this trade; {@code null} for the rows of all trades combined
     */
    public List<KpiRow> findKpis(long planVersionId, Period from, Period to, Long tradeId) {
        JdbcClient.StatementSpec statement = jdbc.sql(KPI.formatted(tradeId == null ? "ck.trade_id is null" : "ck.trade_id = :tradeId"))
                .param("planVersionId", planVersionId)
                .param("fromPeriod", from.firstDay())
                .param("toPeriod", to.firstDay());
        if (tradeId != null) {
            statement = statement.param("tradeId", tradeId);
        }
        return statement.query((rs, rowNum) -> new KpiRow(
                        period(rs),
                        rs.getObject("trade_id", Long.class),
                        rs.getString("trade_code"),
                        rs.getString("kpi_code"),
                        rs.getBigDecimal("plan_value"),
                        rs.getBigDecimal("actual_value")))
                .list();
    }

    private static Period period(ResultSet rs) throws SQLException {
        return Period.ofFirstDay(rs.getObject("period", LocalDate.class));
    }

    /** One {@code close_variance} row to write. MONEY values are USD. */
    public record FrozenVariance(long tradeId, long accountId, BigDecimal planValue, BigDecimal actualValue) {}

    /**
     * One {@code close_kpi} row to write.
     *
     * @param tradeId {@code null} for all trades combined
     * @param planValue {@code null} when undefined (INV-K1)
     * @param actualValue {@code null} when undefined (INV-K1)
     */
    public record FrozenKpi(Long tradeId, String kpiCode, BigDecimal planValue, BigDecimal actualValue) {}

    /**
     * One {@code close_kpi} row as stored, values at 4 decimals.
     *
     * @param tradeId {@code null} for all trades combined
     */
    public record KpiRow(Period period, Long tradeId, String tradeCode, String kpiCode, BigDecimal planValue,
            BigDecimal actualValue) {}
}
