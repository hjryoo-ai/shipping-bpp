package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.TradeView;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.shared.Period;
import java.util.List;

/**
 * Where the variance and KPI figures of a range of months come from.
 *
 * <p>M4 has one implementation, {@link LiveFigures}, which computes open months from the current lines.
 * The month-end close (M5) reads closed months from the close snapshot instead (INV-C7); it puts a
 * source here that splits the range by month and asks the live or the snapshot source for each part.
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
