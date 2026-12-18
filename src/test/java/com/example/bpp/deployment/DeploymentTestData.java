package com.example.bpp.deployment;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.masterdata.NewFxRateSet;
import com.example.bpp.masterdata.NewTrade;
import com.example.bpp.masterdata.NewVessel;
import com.example.bpp.masterdata.Ownership;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.NewPlanVersion;
import com.example.bpp.planning.PlanLineInput;
import com.example.bpp.planning.PlanVersionType;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The deployment example of {@code docs/06-testing.md} section 3 (April 2027, two vessels, two trades) in a
 * database, written through the public APIs. Margins: T1 (5,000,000 − 500,000) ÷ 9000 = 500.00 with a
 * vessel-cost and an other-revenue line that the margin ignores; T2 (3,000,000 − 500,000 − 142,857,143 KRW ×
 * 0.0007 = 100,000.00) ÷ 8000 = 300.00.
 */
public final class DeploymentTestData {

    public static final String ACTOR = "fixture";
    public static final String APRIL = "2027-04";

    private final Vessels vessels;
    private final Trades trades;
    private final FxRateSets fxRateSets;
    private final PlanVersions planVersions;
    private final JdbcClient jdbc;

    public DeploymentTestData(Vessels vessels, Trades trades, FxRateSets fxRateSets, PlanVersions planVersions,
            JdbcClient jdbc) {
        this.vessels = vessels;
        this.trades = trades;
        this.fxRateSets = fxRateSets;
        this.planVersions = planVersions;
        this.jdbc = jdbc;
    }

    /** Vessels 9000011 (6000 CEU) and 9000012 (5000 CEU), trades T1 (30 days) and T2 (15 days). */
    public void fleet() {
        vessels.create(new NewVessel("9000011", "Example Ace", 6000, Ownership.OWNED));
        vessels.create(new NewVessel("9000012", "Example Bay", 5000, Ownership.CHARTERED));
        trades.create(new NewTrade("T1", "Trade one", "KOREA", "EUROPE", 30));
        trades.create(new NewTrade("T2", "Trade two", "KOREA", "NORTH_AMERICA", 15));
    }

    /** An FX rate set with KRW 0.0007 for April 2027. */
    public long rates() {
        long id = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null)).id();
        fxRateSets.putRates(id, List.of(new FxRateView(Period.parse(APRIL), "KRW", new BigDecimal("0.0007"))));
        return id;
    }

    /** A DRAFT version of fiscal year 2027. */
    public long draft(String code, long fxRateSetId) {
        return planVersions.create(
                new NewPlanVersion(code, PlanVersionType.BUDGET, 2027, null, fxRateSetId, null), ACTOR).id();
    }

    /** The demand and margins of the documented example in April 2027. */
    public void exampleDemand(long planVersionId) {
        planVersions.putLines(planVersionId, List.of(
                quantity(APRIL, "T1", "VOL_CEU", "9000"),
                amount(APRIL, "T1", "REV_FREIGHT", "5000000", "USD"),
                amount(APRIL, "T1", "REV_OTHER", "777777", "USD"),
                amount(APRIL, "T1", "COST_PORT", "500000", "USD"),
                amount(APRIL, "T1", "COST_CHARTER", "1000000", "USD"),
                quantity(APRIL, "T2", "VOL_CEU", "8000"),
                amount(APRIL, "T2", "REV_FREIGHT", "3000000", "USD"),
                amount(APRIL, "T2", "COST_BUNKER", "500000", "USD"),
                amount(APRIL, "T2", "COST_CARGO", "142857143", "KRW")), ACTOR);
    }

    /** {@code yyyy-MM vessel trade voyages capacity source} per stored assignment, in API order. */
    public List<String> storedDeployment(long planVersionId) {
        return jdbc.sql("""
                        select to_char(d.period, 'YYYY-MM') || ' ' || v.imo_number || ' ' || t.code || ' ' || d.voyages
                               || ' ' || d.capacity_ceu || ' ' || d.source as line
                        from deployment_assignment d
                        join vessel v on v.id = d.vessel_id
                        join trade t on t.id = d.trade_id
                        where d.plan_version_id = :id
                        order by d.period, v.imo_number, t.code
                        """)
                .param("id", planVersionId)
                .query(String.class)
                .list();
    }

    /** {@code yyyy-MM trade value} per {@code CAP_CEU} plan line, by month and trade code. */
    public List<String> storedCapacity(long planVersionId) {
        return jdbc.sql("""
                        select to_char(l.period, 'YYYY-MM') || ' ' || t.code || ' ' || l.value as line
                        from plan_line l
                        join trade t on t.id = l.trade_id
                        join account a on a.id = l.account_id
                        where l.plan_version_id = :id and a.code = 'CAP_CEU'
                        order by l.period, t.code
                        """)
                .param("id", planVersionId)
                .query(String.class)
                .list();
    }

    public void deactivateVessel(String imoNumber) {
        jdbc.sql("update vessel set active = false where imo_number = :imo").param("imo", imoNumber).update();
    }

    public void deactivateTrade(String code) {
        jdbc.sql("update trade set active = false where code = :code").param("code", code).update();
    }

    public static PlanLineInput quantity(String period, String trade, String account, String value) {
        return new PlanLineInput(Period.parse(period), trade, account, new BigDecimal(value), null);
    }

    public static PlanLineInput amount(String period, String trade, String account, String value, String currency) {
        return new PlanLineInput(Period.parse(period), trade, account, new BigDecimal(value), currency);
    }
}
