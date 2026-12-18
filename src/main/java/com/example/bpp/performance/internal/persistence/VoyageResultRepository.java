package com.example.bpp.performance.internal.persistence;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Read-only sums per account of a voyage's estimate ({@code voyage_estimate_line}) and of the actual lines
 * linked to it, converted to USD line by line like {@code docs/sql/variance.sql}: {@code round(value ×
 * rate, 2)} per line, then summed. One FX rate set and one month for every line. Joins the caller's
 * transaction.
 */
@Repository
public class VoyageResultRepository {

    /** {@code %s} is the line table with alias {@code l}. */
    private static final String SUMS = """
            select a.code as account_code,
                   sum(case
                           when a.unit <> 'MONEY' then l.value
                           when l.currency = 'USD' then l.value
                           else round(l.value * fx.rate_to_usd, 2)
                       end) as value,
                   string_agg(distinct l.currency, ',' order by l.currency)
                       filter (where a.unit = 'MONEY' and l.currency <> 'USD' and fx.rate_to_usd is null) as missing_currencies
            from %s l
            join account a on a.id = l.account_id
            left join fx_rate fx on fx.fx_rate_set_id = :fxRateSetId and fx.period = :period and fx.currency = l.currency
            where l.voyage_id = :voyageId
            group by a.code
            order by a.code
            """;

    private final JdbcClient jdbc;

    VoyageResultRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Sums of the estimate lines; converted with the rates of {@code period} in {@code fxRateSetId}. */
    public List<AccountSum> estimate(long voyageId, long fxRateSetId, Period period) {
        return sums("voyage_estimate_line", voyageId, fxRateSetId, period);
    }

    /** Sums of the actual lines linked to the voyage, whatever their month; converted as {@link #estimate}. */
    public List<AccountSum> actual(long voyageId, long fxRateSetId, Period period) {
        return sums("actual_line", voyageId, fxRateSetId, period);
    }

    private List<AccountSum> sums(String table, long voyageId, long fxRateSetId, Period period) {
        return jdbc.sql(SUMS.formatted(table))
                .param("voyageId", voyageId)
                .param("fxRateSetId", fxRateSetId)
                .param("period", period.firstDay())
                .query(VoyageResultRepository::toSum)
                .list();
    }

    private static AccountSum toSum(ResultSet rs, int rowNum) throws SQLException {
        String missing = rs.getString("missing_currencies");
        return new AccountSum(rs.getString("account_code"), rs.getBigDecimal("value"),
                missing == null ? List.of() : Arrays.asList(missing.split(",")));
    }

    /**
     * The sum of one account. {@code value} is USD for a {@code MONEY} account and leaves out the lines
     * whose currency is in {@code missingCurrencies}: do not show it then.
     */
    public record AccountSum(String accountCode, BigDecimal value, List<String> missingCurrencies) {

        public AccountSum {
            missingCurrencies = List.copyOf(missingCurrencies);
        }
    }
}
