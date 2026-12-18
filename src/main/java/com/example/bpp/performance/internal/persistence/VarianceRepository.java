package com.example.bpp.performance.internal.persistence;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The read model of {@code docs/sql/variance.sql}. Read only; joins {@code plan_line},
 * {@code plan_version}, {@code fx_rate}, {@code account} and {@code trade} as {@code docs/03-database.md}
 * section 4 allows. Joins the caller's transaction.
 *
 * <p>The statement is the reference SQL with two additions: {@code trade_id} in the result, and an
 * optional trade filter inside both aggregations. {@code VarianceSqlTests} checks that it returns what the
 * reference SQL returns.
 */
@Repository
public class VarianceRepository {

    private static final String FX = """
            with fx as (
                select r.period, r.currency, r.rate_to_usd
                from fx_rate r
                join plan_version pv on pv.fx_rate_set_id = r.fx_rate_set_id
                where pv.id = :planVersionId
            )
            """;

    /** {@code %1$s} and {@code %2$s} are the fixed trade filters of the plan and actual aggregation, or empty. */
    private static final String VARIANCE = FX + """
            ,
            p as (
                select pl.period, pl.trade_id, pl.account_id,
                       sum(case
                               when a.unit <> 'MONEY' then pl.value
                               when pl.currency = 'USD' then pl.value
                               else round(pl.value * fx.rate_to_usd, 2)
                           end) as value,
                       count(*) filter (where a.unit = 'MONEY' and pl.currency <> 'USD' and fx.rate_to_usd is null) as missing_fx
                from plan_line pl
                join account a on a.id = pl.account_id
                left join fx on fx.period = pl.period and fx.currency = pl.currency
                where pl.plan_version_id = :planVersionId
                  and pl.period between :fromPeriod and :toPeriod%1$s
                group by pl.period, pl.trade_id, pl.account_id
            ),
            act as (
                select al.period, al.trade_id, al.account_id,
                       sum(case
                               when a.unit <> 'MONEY' then al.value
                               when al.currency = 'USD' then al.value
                               else round(al.value * fx.rate_to_usd, 2)
                           end) as value,
                       count(*) filter (where a.unit = 'MONEY' and al.currency <> 'USD' and fx.rate_to_usd is null) as missing_fx
                from actual_line al
                join account a on a.id = al.account_id
                left join fx on fx.period = al.period and fx.currency = al.currency
                where al.period between :fromPeriod and :toPeriod%2$s
                group by al.period, al.trade_id, al.account_id
            )
            select period,
                   trade_id,
                   t.code                                         as trade_code,
                   a.code                                         as account_code,
                   a.type                                         as account_type,
                   a.cost_class                                   as cost_class,
                   coalesce(p.value, 0)                           as plan_value,
                   coalesce(act.value, 0)                         as actual_value,
                   coalesce(act.value, 0) - coalesce(p.value, 0)  as variance,
                   case
                       when coalesce(p.value, 0) = 0 then null
                       else round((coalesce(act.value, 0) - p.value) / abs(p.value) * 100, 2)
                   end                                            as variance_pct,
                   coalesce(p.missing_fx, 0) + coalesce(act.missing_fx, 0) as missing_fx
            from p
            full outer join act using (period, trade_id, account_id)
            join trade t on t.id = trade_id
            join account a on a.id = account_id
            order by period, t.code, a.sort_order
            """;

    /** The (month, currency) pairs without a rate, among the lines {@link #VARIANCE} converts. */
    private static final String MISSING_RATES = FX + """
            select l.period, l.currency
            from (
                select pl.period, pl.currency
                from plan_line pl
                join account a on a.id = pl.account_id
                where pl.plan_version_id = :planVersionId
                  and pl.period between :fromPeriod and :toPeriod%1$s
                  and a.unit = 'MONEY' and pl.currency <> 'USD'
                union
                select al.period, al.currency
                from actual_line al
                join account a on a.id = al.account_id
                where al.period between :fromPeriod and :toPeriod%2$s
                  and a.unit = 'MONEY' and al.currency <> 'USD'
            ) l
            left join fx on fx.period = l.period and fx.currency = l.currency
            where fx.rate_to_usd is null
            order by l.period, l.currency
            """;

    private static final String PLAN_TRADE_FILTER = "\n      and pl.trade_id = :tradeId";
    private static final String ACTUAL_TRADE_FILTER = "\n      and al.trade_id = :tradeId";

    private final JdbcClient jdbc;

    VarianceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The variance statement as run for {@code tradeId}; for the explain plan of the performance check. */
    public static String varianceSql(Long tradeId) {
        return withTradeFilter(VARIANCE, tradeId);
    }

    /**
     * Rows ordered by month, trade code and account sort order. Rows with {@code missingFx > 0} have
     * figures that leave out unconverted lines: do not show them.
     *
     * @param tradeId only this trade; {@code null} for all
     */
    public List<VarianceRow> find(long planVersionId, Period from, Period to, Long tradeId) {
        return bind(jdbc.sql(varianceSql(tradeId)), planVersionId, from, to, tradeId)
                .query(VarianceRepository::toRow)
                .list();
    }

    /** Distinct (month, currency) of non-USD lines without a rate, ordered by month and currency. */
    public List<MissingRate> findMissingRates(long planVersionId, Period from, Period to, Long tradeId) {
        return bind(jdbc.sql(withTradeFilter(MISSING_RATES, tradeId)), planVersionId, from, to, tradeId)
                .query((rs, rowNum) -> new MissingRate(
                        Period.ofFirstDay(rs.getObject("period", LocalDate.class)), rs.getString("currency")))
                .list();
    }

    /** The parameters of {@link #varianceSql}. */
    public static JdbcClient.StatementSpec bind(
            JdbcClient.StatementSpec statement, long planVersionId, Period from, Period to, Long tradeId) {
        statement = statement
                .param("planVersionId", planVersionId)
                .param("fromPeriod", from.firstDay())
                .param("toPeriod", to.firstDay());
        return tradeId == null ? statement : statement.param("tradeId", tradeId);
    }

    /** Only fixed SQL fragments are inserted; values are parameters. */
    private static String withTradeFilter(String sql, Long tradeId) {
        return tradeId == null ? sql.formatted("", "") : sql.formatted(PLAN_TRADE_FILTER, ACTUAL_TRADE_FILTER);
    }

    private static VarianceRow toRow(ResultSet rs, int rowNum) throws SQLException {
        return new VarianceRow(
                Period.ofFirstDay(rs.getObject("period", LocalDate.class)),
                rs.getLong("trade_id"),
                rs.getString("trade_code"),
                rs.getString("account_code"),
                rs.getBigDecimal("plan_value"),
                rs.getBigDecimal("actual_value"),
                rs.getBigDecimal("variance"),
                rs.getBigDecimal("variance_pct"),
                rs.getLong("missing_fx"));
    }

    /** One result row; {@code variancePct} is {@code null} when the plan is zero. */
    public record VarianceRow(
            Period period,
            long tradeId,
            String tradeCode,
            String accountCode,
            BigDecimal planValue,
            BigDecimal actualValue,
            BigDecimal variance,
            BigDecimal variancePct,
            long missingFx) {}

    /** A month and currency that a non-USD line needs and the FX rate set lacks. */
    public record MissingRate(Period period, String currency) {}
}
