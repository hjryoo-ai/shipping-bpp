package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.CostClass;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.VesselView;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.PlanLineView;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.FxRateMissingException;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Precision;
import com.example.bpp.shared.Violation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Builds the optimizer's input from the plan version and masterdata ({@code docs/02-domain-model.md}
 * section 7, "문제 입력"). Reads through the public APIs of planning and masterdata only; joins the caller's
 * transaction.
 */
@Component
class ProblemBuilder {

    private static final String VOLUME = "VOL_CEU";
    private static final String FREIGHT = "REV_FREIGHT";

    private final PlanVersions planVersions;
    private final Vessels vessels;
    private final Trades trades;
    private final Accounts accounts;
    private final FxRateSets fxRateSets;

    ProblemBuilder(PlanVersions planVersions, Vessels vessels, Trades trades, Accounts accounts, FxRateSets fxRateSets) {
        this.planVersions = planVersions;
        this.vessels = vessels;
        this.trades = trades;
        this.accounts = accounts;
        this.fxRateSets = fxRateSets;
    }

    /**
     * @param periods distinct months of the version's fiscal year, ascending
     * @throws FxRateMissingException with one error per (month, currency) without a rate, by month and
     *     currency, when a line that the margin needs is not in USD and has no rate
     */
    DeploymentProblem build(PlanVersionView version, List<Period> periods) {
        List<DeploymentProblem.Vessel> problemVessels = vessels.list().stream()
                .filter(VesselView::active)
                .map(vessel -> new DeploymentProblem.Vessel(vessel.imoNumber(), vessel.capacityCeu()))
                .toList();
        List<TradeView> eligible = trades.list().stream()
                .filter(trade -> trade.active() && trade.roundVoyageDays() != null)
                .toList();
        List<DeploymentProblem.Trade> problemTrades = eligible.stream()
                .map(trade -> new DeploymentProblem.Trade(trade.code(), trade.roundVoyageDays()))
                .toList();
        Set<String> eligibleCodes = eligible.stream().map(TradeView::code).collect(Collectors.toSet());
        Set<String> marginAccounts = accounts.list().stream()
                .filter(account -> account.code().equals(FREIGHT)
                        || (account.isCost() && account.costClass() == CostClass.VOYAGE))
                .map(AccountView::code)
                .collect(Collectors.toSet());
        Map<String, BigDecimal> rates = new HashMap<>();
        for (FxRateView rate : fxRateSets.listRates(version.fxRateSetId())) {
            rates.put(rate.period() + " " + rate.currency(), rate.rateToUsd());
        }

        Map<Period, Set<String>> missingRates = new TreeMap<>();
        List<DeploymentProblem.Demand> demand = new ArrayList<>();
        for (Period period : periods) {
            Map<String, List<PlanLineView>> linesByTrade = new LinkedHashMap<>();
            for (PlanLineView line : planVersions.listLines(version.id(), period, null)) {
                if (eligibleCodes.contains(line.tradeCode())) {
                    linesByTrade.computeIfAbsent(line.tradeCode(), _ -> new ArrayList<>()).add(line);
                }
            }
            for (Map.Entry<String, List<PlanLineView>> trade : linesByTrade.entrySet()) {
                BigDecimal volume = null;
                Money revenue = Money.zero(Money.USD);
                Money voyageCost = Money.zero(Money.USD);
                Set<String> missing = new TreeSet<>();
                for (PlanLineView line : trade.getValue()) {
                    if (line.accountCode().equals(VOLUME)) {
                        volume = line.value().number();
                    } else if (marginAccounts.contains(line.accountCode())
                            && line.value() instanceof LineValue.Amount(Money money)) {
                        // Each line on its own, 2 decimals HALF_UP, then summed (docs/02-domain-model.md section 1).
                        Money usd = money;
                        if (!money.isUsd()) {
                            BigDecimal rate = rates.get(period + " " + money.currencyCode());
                            if (rate == null) {
                                missing.add(money.currencyCode());
                                continue;
                            }
                            usd = money.toUsd(rate);
                        }
                        if (line.accountCode().equals(FREIGHT)) {
                            revenue = revenue.plus(usd);
                        } else {
                            voyageCost = voyageCost.plus(usd);
                        }
                    }
                }
                if (volume == null) {
                    // No VOL_CEU line: no demand, and no rate is needed for the trade's other lines.
                    continue;
                }
                if (!missing.isEmpty()) {
                    missingRates.computeIfAbsent(period, _ -> new TreeSet<>()).addAll(missing);
                    continue;
                }
                BigDecimal margin = Precision.PER_UNIT.divide(revenue.minus(voyageCost).amount(), volume)
                        .orElse(BigDecimal.ZERO);
                demand.add(new DeploymentProblem.Demand(period, trade.getKey(), volume, Money.usd(margin)));
            }
        }
        if (!missingRates.isEmpty()) {
            List<Violation> errors = new ArrayList<>();
            missingRates.forEach((period, currencies) -> currencies.forEach(
                    currency -> errors.add(Violation.of("No FX rate for " + currency + " in " + period))));
            throw new FxRateMissingException(errors);
        }
        List<DeploymentProblem.PeriodDays> days = periods.stream().map(DeploymentProblem.PeriodDays::of).toList();
        return new DeploymentProblem(days, problemVessels, problemTrades, demand);
    }
}
