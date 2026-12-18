package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Variance and KPIs of a plan version against actuals for a range of months ({@code getVariance},
 * {@code getKpis}). The request checks live here; the figures come from {@link FiguresSource}.
 */
@Service
@Transactional(readOnly = true)
public class PerformanceReportService {

    /** {@code from} to {@code to}, both included, covers at most this many months (contract parameter {@code ToPeriod}). */
    static final int MAX_MONTHS = 12;

    private final PlanVersions planVersions;
    private final Trades trades;
    private final FiguresSource figures;

    PerformanceReportService(PlanVersions planVersions, Trades trades, FiguresSource figures) {
        this.planVersions = planVersions;
        this.trades = trades;
        this.figures = figures;
    }

    /**
     * @param tradeCode only this trade; {@code null} for all. An unknown code gives no lines
     * @throws ValidationFailedException at {@code planVersionId} (no such version) and {@code to} (before
     *     {@code from}, or a range of more than 12 months, both ends included), all reported together
     * @throws com.example.bpp.shared.FxRateMissingException when a non-USD line has no rate
     */
    public List<VarianceLine> variance(long planVersionId, Period from, Period to, String tradeCode) {
        return query(planVersionId, from, to, tradeCode, scope -> figures.variance(scope.version, from, to, scope.trade));
    }

    /**
     * @param tradeCode the KPIs of this trade; {@code null} for all trades combined. An unknown code gives no lines
     * @throws ValidationFailedException as {@link #variance}
     * @throws com.example.bpp.shared.FxRateMissingException as {@link #variance}
     */
    public List<KpiLine> kpis(long planVersionId, Period from, Period to, String tradeCode) {
        return query(planVersionId, from, to, tradeCode, scope -> figures.kpis(scope.version, from, to, scope.trade));
    }

    private <T> List<T> query(long planVersionId, Period from, Period to, String tradeCode,
            Function<Scope, List<T>> read) {
        List<Violation> errors = new ArrayList<>();
        Optional<PlanVersionView> version = planVersions.findById(planVersionId);
        if (version.isEmpty()) {
            errors.add(Violation.at("planVersionId", "Unknown plan version " + planVersionId));
        }
        if (to.isBefore(from)) {
            errors.add(Violation.at("to", "must not be before from (" + from + ")"));
        } else if (to.isAfter(from.plusMonths(MAX_MONTHS - 1))) {
            errors.add(Violation.at("to", "must be within " + MAX_MONTHS + " months of from, both included ("
                    + from.plusMonths(MAX_MONTHS - 1) + " at the latest)"));
        }
        if (!errors.isEmpty()) {
            throw new ValidationFailedException(errors);
        }
        TradeView trade = null;
        if (tradeCode != null) {
            Optional<TradeView> found = trades.findByCode(tradeCode);
            if (found.isEmpty()) {
                return List.of();
            }
            trade = found.get();
        }
        return read.apply(new Scope(version.get(), trade));
    }

    private record Scope(PlanVersionView version, TradeView trade) {}
}
