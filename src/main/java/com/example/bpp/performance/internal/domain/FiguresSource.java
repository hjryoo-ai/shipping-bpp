package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.TradeView;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.shared.Period;
import java.util.List;

/**
 * Where the variance and KPI figures of a range of months come from.
 *
 * <p>The one implementation is {@link PeriodRoutedFigures}: it reads a month closed against the asked
 * plan version from the close snapshot ({@link SnapshotFigures}, INV-C7) and computes every other month
 * from the current lines ({@link LiveFigures}), splitting a mixed range by month.
 */
interface FiguresSource {

    /**
     * Variance lines ordered by month, trade code and account sort order.
     *
     * @param trade only this trade; {@code null} for all
     * @throws com.example.bpp.shared.FxRateMissingException when a non-USD line of the selection has no
     *     rate in the plan version's FX rate set, one error per month and currency
     */
    List<VarianceLine> variance(PlanVersionView version, Period from, Period to, TradeView trade);

    /**
     * KPI lines ordered by month and {@link KpiCode}.
     *
     * @param trade the KPIs of this trade; {@code null} for all trades combined
     * @throws com.example.bpp.shared.FxRateMissingException as {@link #variance}
     */
    List<KpiLine> kpis(PlanVersionView version, Period from, Period to, TradeView trade);
}
