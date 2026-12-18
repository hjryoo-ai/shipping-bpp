package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.performance.internal.persistence.CloseSnapshotRepository;
import com.example.bpp.performance.internal.persistence.CloseSnapshotRepository.KpiRow;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Figures of closed months from the close snapshot ({@code close_variance}, {@code close_kpi}), shaped
 * exactly like {@link LiveFigures} gives them before the close (INV-C7). Only for months closed against
 * {@code version}; never throws {@link com.example.bpp.shared.FxRateMissingException} (INV-C5 held at the
 * close). Joins the caller's transaction.
 */
@Component
class SnapshotFigures {

    private static final Comparator<KpiLine> MONTH_THEN_KPI =
            Comparator.comparing(KpiLine::period).thenComparing(KpiLine::code);

    private final CloseSnapshotRepository snapshots;
    private final Accounts accounts;

    SnapshotFigures(CloseSnapshotRepository snapshots, Accounts accounts) {
        this.snapshots = snapshots;
        this.accounts = accounts;
    }

    /** The frozen variance lines, ordered by month, trade code and account sort order. */
    List<VarianceLine> variance(PlanVersionView version, Period from, Period to, TradeView trade) {
        Map<String, AccountView> accountsByCode = accounts.list().stream()
                .collect(Collectors.toMap(AccountView::code, Function.identity()));
        return snapshots.findVariance(version.id(), from, to, trade == null ? null : trade.id()).stream()
                .map(row -> LiveFigures.line(row, accountsByCode.get(row.accountCode())))
                .toList();
    }

    /**
     * The frozen KPI lines of the trade, or of all trades combined when {@code trade} is {@code null},
     * ordered by month and {@link KpiCode}. Values have the KPI's decimals again.
     */
    List<KpiLine> kpis(PlanVersionView version, Period from, Period to, TradeView trade) {
        return snapshots.findKpis(version.id(), from, to, trade == null ? null : trade.id()).stream()
                .map(SnapshotFigures::line)
                .sorted(MONTH_THEN_KPI)
                .toList();
    }

    private static KpiLine line(KpiRow row) {
        KpiCode code = KpiCode.valueOf(row.kpiCode());
        return new KpiLine(row.period(), row.tradeId(), row.tradeCode(), code,
                rescale(code, row.planValue()), rescale(code, row.actualValue()));
    }

    /** Stored at 4 decimals; the value was rounded to the KPI's decimals before it was stored, so this is exact. */
    private static BigDecimal rescale(KpiCode code, BigDecimal stored) {
        return stored == null ? null : code.precision().round(stored);
    }
}
