package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.performance.internal.persistence.VarianceRepository;
import com.example.bpp.performance.internal.persistence.VarianceRepository.MissingRate;
import com.example.bpp.performance.internal.persistence.VarianceRepository.VarianceRow;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.shared.FxRateMissingException;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Violation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Figures computed from the current plan and actual lines with {@code docs/sql/variance.sql}: open and
 * closing months, and closed months asked for with another plan version than the close's. Not a
 * {@link FiguresSource} itself; {@link PeriodRoutedFigures} picks it or {@link SnapshotFigures} per month.
 * The month-end close freezes what {@link #variance} returns. Joins the caller's transaction.
 */
@Component
class LiveFigures {

    private final VarianceRepository variance;
    private final Accounts accounts;

    LiveFigures(VarianceRepository variance, Accounts accounts) {
        this.variance = variance;
        this.accounts = accounts;
    }

    /** As {@link FiguresSource#variance}. */
    List<VarianceLine> variance(PlanVersionView version, Period from, Period to, TradeView trade) {
        Long tradeId = trade == null ? null : trade.id();
        List<VarianceRow> rows = variance.find(version.id(), from, to, tradeId);
        if (rows.stream().anyMatch(row -> row.missingFx() > 0)) {
            List<Violation> errors = variance.findMissingRates(version.id(), from, to, tradeId).stream()
                    .map(LiveFigures::violation)
                    .toList();
            throw new FxRateMissingException("Plan version " + version.code()
                    + " has no FX rate for some non-USD lines; no figures are given", errors);
        }
        Map<String, AccountView> accountsByCode = accounts.list().stream()
                .collect(Collectors.toMap(AccountView::code, Function.identity()));
        return rows.stream().map(row -> line(row, accountsByCode.get(row.accountCode()))).toList();
    }

    /** As {@link FiguresSource#kpis}. */
    List<KpiLine> kpis(PlanVersionView version, Period from, Period to, TradeView trade) {
        List<VarianceLine> lines = variance(version, from, to, trade);
        return trade == null ? KpiAggregation.allTrades(lines) : KpiAggregation.perTrade(lines);
    }

    static Violation violation(MissingRate missing) {
        return Violation.of("No FX rate for " + missing.currency() + " in " + missing.period());
    }

    /** A read-model row as a line; {@link SnapshotFigures} uses it for frozen rows too. */
    static VarianceLine line(VarianceRow row, AccountView account) {
        return new VarianceLine(row.period(), row.tradeId(), row.tradeCode(), account,
                value(account, row.planValue()), value(account, row.actualValue()), value(account, row.variance()),
                row.variancePct());
    }

    /** A USD amount for a {@code MONEY} account, a quantity otherwise. */
    private static LineValue value(AccountView account, BigDecimal number) {
        return account.isMoney() ? new LineValue.Amount(Money.usd(number)) : new LineValue.Quantity(number);
    }
}
