package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.TradeView;
import com.example.bpp.performance.internal.persistence.PeriodCloseRepository;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.shared.FxRateMissingException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Violation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * The {@link FiguresSource}: splits the range into runs of consecutive months and reads each run from
 * the close snapshot when its months are {@code CLOSED} against {@code version} (INV-C7), otherwise from
 * the current lines. The parts are joined in month order, so a mixed range has the same shape and order
 * as an all-open one.
 *
 * <p>A missing FX rate can only come from live months. When several live runs lack rates, one
 * {@link FxRateMissingException} carries the errors of all of them, in month order, as a single live
 * query over the range would.
 */
@Component
class PeriodRoutedFigures implements FiguresSource {

    private final LiveFigures live;
    private final SnapshotFigures snapshot;
    private final PeriodCloseRepository closes;

    PeriodRoutedFigures(LiveFigures live, SnapshotFigures snapshot, PeriodCloseRepository closes) {
        this.live = live;
        this.snapshot = snapshot;
        this.closes = closes;
    }

    @Override
    public List<VarianceLine> variance(PlanVersionView version, Period from, Period to, TradeView trade) {
        return route(version, from, to, new Reader<>() {
            @Override
            public List<VarianceLine> live(Period runFrom, Period runTo) {
                return live.variance(version, runFrom, runTo, trade);
            }

            @Override
            public List<VarianceLine> snapshot(Period runFrom, Period runTo) {
                return snapshot.variance(version, runFrom, runTo, trade);
            }
        });
    }

    @Override
    public List<KpiLine> kpis(PlanVersionView version, Period from, Period to, TradeView trade) {
        return route(version, from, to, new Reader<>() {
            @Override
            public List<KpiLine> live(Period runFrom, Period runTo) {
                return live.kpis(version, runFrom, runTo, trade);
            }

            @Override
            public List<KpiLine> snapshot(Period runFrom, Period runTo) {
                return snapshot.kpis(version, runFrom, runTo, trade);
            }
        });
    }

    private <T> List<T> route(PlanVersionView version, Period from, Period to, Reader<T> reader) {
        Set<Period> frozen = new HashSet<>(closes.findClosed(version.id(), from, to));
        if (frozen.isEmpty()) {
            return reader.live(from, to);
        }
        List<T> result = new ArrayList<>();
        List<Violation> missingRates = new ArrayList<>();
        String missingDetail = null;
        Period runFrom = from;
        while (true) {
            boolean closed = frozen.contains(runFrom);
            Period runTo = runFrom;
            while (runTo.isBefore(to) && frozen.contains(runTo.next()) == closed) {
                runTo = runTo.next();
            }
            if (closed) {
                result.addAll(reader.snapshot(runFrom, runTo));
            } else {
                try {
                    result.addAll(reader.live(runFrom, runTo));
                } catch (FxRateMissingException e) {
                    missingRates.addAll(e.errors());
                    missingDetail = e.detail();
                }
            }
            if (!runTo.isBefore(to)) {
                break;
            }
            runFrom = runTo.next();
        }
        if (!missingRates.isEmpty()) {
            throw new FxRateMissingException(missingDetail, missingRates);
        }
        return List.copyOf(result);
    }

    /** Reads one run of consecutive months from either source. */
    private interface Reader<T> {

        List<T> live(Period runFrom, Period runTo);

        List<T> snapshot(Period runFrom, Period runTo);
    }
}
