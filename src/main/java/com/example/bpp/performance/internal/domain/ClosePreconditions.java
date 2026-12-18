package com.example.bpp.performance.internal.domain;

import com.example.bpp.performance.BlockingLoad;
import com.example.bpp.performance.CloseBlockingLoads;
import com.example.bpp.performance.internal.persistence.PeriodCloseRepository;
import com.example.bpp.performance.internal.persistence.PeriodCloseRepository.CloseRow;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.shared.ClosePreconditionsFailedException;
import com.example.bpp.shared.FxRateMissingException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Violation;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The close preconditions of {@code docs/02-domain-model.md} section 8: the month has ended, INV-C2,
 * INV-C3, INV-C4 and INV-C5, in that order, every violation reported. INV-C1 is checked by the caller.
 * Joins the caller's transaction; the month-end close runs it once on request and once more in its
 * snapshot transaction, after its {@code CLOSING} row is committed and before the snapshot is computed.
 */
@Component
class ClosePreconditions {

    private final PeriodCloseRepository closes;
    private final CloseBlockingLoads loads;
    private final LiveFigures live;
    private final Clock clock;

    ClosePreconditions(PeriodCloseRepository closes, CloseBlockingLoads loads, LiveFigures live, Clock clock) {
        this.closes = closes;
        this.loads = loads;
        this.live = live;
        this.clock = clock;
    }

    /**
     * @return the variance of the whole month against {@code version}, from the current lines; the
     *     snapshot is exactly these lines
     * @throws ClosePreconditionsFailedException with every violated condition
     */
    List<VarianceLine> check(Period period, PlanVersionView version) {
        List<Violation> errors = new ArrayList<>();

        Period current = Period.containing(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC));
        if (!period.isBefore(current)) {
            errors.add(Violation.at("period", period + " has not ended yet; only a month before " + current
                    + " can be closed"));
        }

        // INV-C2
        if (!version.isConfirmed()) {
            errors.add(Violation.at("planVersionId", "Plan version " + version.code() + " is " + version.status()
                    + "; a close compares with a CONFIRMED version"));
        }
        if (version.fiscalYear() != period.year()) {
            errors.add(Violation.at("planVersionId", "Plan version " + version.code() + " is for fiscal year "
                    + version.fiscalYear() + ", not " + period.year()));
        }

        // INV-C3: any other month with a row (closing or closed) makes this not the first close.
        if (closes.existsOtherThan(period)) {
            Period previous = period.previous();
            Optional<CloseStatus> state = closes.find(previous).map(CloseRow::status);
            if (state.isEmpty() || state.get() != CloseStatus.CLOSED) {
                errors.add(Violation.at("period", "The previous month " + previous + " is "
                        + state.orElse(CloseStatus.OPEN) + ", not CLOSED"));
            }
        }

        // INV-C4, before the variance is read: a batch committed as running is seen here.
        for (BlockingLoad load : loads.find()) {
            errors.add(Violation.of(message(load)));
        }

        // INV-C5
        List<VarianceLine> lines = List.of();
        try {
            lines = live.variance(version, period, period, null);
        } catch (FxRateMissingException e) {
            errors.addAll(e.errors());
        }

        if (!errors.isEmpty()) {
            throw new ClosePreconditionsFailedException("Period " + period + " cannot be closed", errors);
        }
        return lines;
    }

    static String message(BlockingLoad load) {
        String feed = load.sourceSystem() + " " + load.feed();
        if (load.inProgress()) {
            return "load batch " + load.loadBatchId() + " (" + feed + ") is still " + load.status();
        }
        return "load batch " + load.loadBatchId() + " (" + feed + ") failed reconciliation and no later " + feed
                + " load was applied";
    }
}
