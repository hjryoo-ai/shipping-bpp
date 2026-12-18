package com.example.bpp.performance.internal.web;

import com.example.bpp.performance.internal.domain.VoyageFigures;
import com.example.bpp.performance.internal.domain.VoyageResult;
import com.example.bpp.shared.Precision;
import java.math.BigDecimal;

/** Contract schemas {@code VoyageResult} and {@code VoyageFigures}. */
record VoyageResultResponse(long voyageId, Figures estimate, Figures actual) {

    static VoyageResultResponse of(VoyageResult result) {
        return new VoyageResultResponse(result.voyageId(), Figures.of(result.estimate()), Figures.of(result.actual()));
    }

    /** USD amounts 2 decimals, days 2 (a quantity), per-day values 2, utilization 4. */
    record Figures(
            BigDecimal revenue,
            BigDecimal voyageCost,
            BigDecimal vesselCost,
            BigDecimal result,
            BigDecimal days,
            BigDecimal resultPerDay,
            BigDecimal tcePerDay,
            BigDecimal utilization) {

        static Figures of(VoyageFigures figures) {
            return new Figures(
                    Precision.USD_AMOUNT.round(figures.revenue().amount()),
                    Precision.USD_AMOUNT.round(figures.voyageCost().amount()),
                    Precision.USD_AMOUNT.round(figures.vesselCost().amount()),
                    Precision.USD_AMOUNT.round(figures.result().amount()),
                    Precision.QUANTITY.round(figures.days()),
                    figures.resultPerDay(),
                    figures.tcePerDay(),
                    figures.utilization());
        }
    }
}
