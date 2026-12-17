package com.example.bpp.planning;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.masterdata.NewFxRateSet;
import com.example.bpp.masterdata.NewTrade;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Test data for the planning module, written through the public APIs of masterdata and planning.
 * Each test calls it for its own data; the tables are emptied before every test.
 */
public final class PlanningTestData {

    public static final String ACTOR = "fixture";

    private final Trades trades;
    private final FxRateSets fxRateSets;
    private final PlanVersions planVersions;
    private final JdbcClient jdbc;

    public PlanningTestData(Trades trades, FxRateSets fxRateSets, PlanVersions planVersions, JdbcClient jdbc) {
        this.trades = trades;
        this.fxRateSets = fxRateSets;
        this.planVersions = planVersions;
        this.jdbc = jdbc;
    }

    /** Trades KR-EU and KR-NA. */
    public void trades() {
        trades.create(new NewTrade("KR-EU", "Korea to Europe", "KOREA", "EUROPE", 60));
        trades.create(new NewTrade("KR-NA", "Korea to North America", "KOREA", "NORTH_AMERICA", 45));
    }

    /** An unlocked FX rate set with the given rates. */
    public long fxRateSet(String code, FxRateView... rates) {
        long id = fxRateSets.create(new NewFxRateSet(code, null)).id();
        if (rates.length > 0) {
            fxRateSets.putRates(id, Arrays.asList(rates));
        }
        return id;
    }

    /** The golden rates of January 2027: KRW 0.0007, EUR 1.1. */
    public long budgetRates() {
        return fxRateSet("FY2027-BUDGET", rate("2027-01", "KRW", "0.0007"), rate("2027-01", "EUR", "1.1"));
    }

    /** A DRAFT version of fiscal year 2027. */
    public long draft(String code, long fxRateSetId) {
        return planVersions.create(
                new NewPlanVersion(code, PlanVersionType.BUDGET, 2027, null, fxRateSetId, null), ACTOR).id();
    }

    public void lines(long planVersionId, PlanLineInput... lines) {
        planVersions.putLines(planVersionId, List.of(lines), ACTOR);
    }

    public PlanVersionView confirm(long planVersionId) {
        return planVersions.confirm(planVersionId, ACTOR);
    }

    /** {@code yyyy-MM trade account value currency} per line of a version, ordered by month, trade and account sort order. */
    public List<String> storedLines(long planVersionId) {
        return jdbc.sql("""
                        select to_char(l.period, 'YYYY-MM') || ' ' || t.code || ' ' || a.code || ' ' || l.value
                               || coalesce(' ' || l.currency, '') as line
                        from plan_line l
                        join trade t on t.id = l.trade_id
                        join account a on a.id = l.account_id
                        where l.plan_version_id = :id
                        order by l.period, t.code, a.sort_order
                        """)
                .param("id", planVersionId)
                .query(String.class)
                .list();
    }

    public long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    public boolean isLocked(long fxRateSetId) {
        return jdbc.sql("select locked from fx_rate_set where id = :id").param("id", fxRateSetId)
                .query(Boolean.class).single();
    }

    public String status(long planVersionId) {
        return jdbc.sql("select status from plan_version where id = :id").param("id", planVersionId)
                .query(String.class).single();
    }

    public static FxRateView rate(String period, String currency, String rateToUsd) {
        return new FxRateView(Period.parse(period), currency, new BigDecimal(rateToUsd));
    }

    public static PlanLineInput quantity(String period, String trade, String account, String value) {
        return new PlanLineInput(Period.parse(period), trade, account, new BigDecimal(value), null);
    }

    public static PlanLineInput amount(String period, String trade, String account, String value, String currency) {
        return new PlanLineInput(Period.parse(period), trade, account, new BigDecimal(value), currency);
    }
}
