package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.VesselView;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Violation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Checks deployment assignments before they are saved, whoever wrote them: a {@code PUT} request or an
 * optimizer ({@code docs/02-domain-model.md} section 7, "구현 결정 (M6)"). Collects every violation with a
 * pointer from the root of the body ({@code assignments[2].voyages}). Values that were not recognized are
 * never repeated in a message. Pure: masterdata is read by the caller and passed in.
 */
final class AssignmentChecks {

    /** {@code deployment_assignment.voyages numeric(6,2)}. */
    private static final int VOYAGES_SCALE = 2;
    private static final int VOYAGES_INTEGER_DIGITS = 4;

    private AssignmentChecks() {}

    /** One assignment as written by the caller; any component may be missing. */
    record Candidate(Period period, String vesselImoNumber, String tradeCode, BigDecimal voyages) {}

    /**
     * What an assignment may name.
     *
     * @param periodAllowed whether a month may be planned
     * @param periodMessage the message for a month that may not
     * @param vessels the vessels that may be named, by IMO number
     * @param trades the trades that may be named, by code
     * @param zeroVoyagesAllowed {@code true} for a request, where {@code 0} empties the month
     */
    record Rules(Predicate<Period> periodAllowed, String periodMessage, Map<String, VesselView> vessels,
            Map<String, TradeView> trades, boolean zeroVoyagesAllowed) {

        /** A {@code PUT}: any month of the fiscal year, any vessel and trade (inactive ones are refused). */
        static Rules forRequest(int fiscalYear, List<VesselView> vessels, List<TradeView> trades) {
            return new Rules(period -> period.year() == fiscalYear, "must be in fiscal year " + fiscalYear,
                    byKey(vessels, VesselView::imoNumber), byKey(trades, TradeView::code), true);
        }

        /** An optimizer's result: the requested months and the vessels and trades of the problem only. */
        static Rules forSolution(DeploymentProblem problem, List<VesselView> vessels, List<TradeView> trades) {
            Set<Period> periods = problem.periods().stream().map(DeploymentProblem.PeriodDays::period)
                    .collect(Collectors.toSet());
            Set<String> vesselNumbers = problem.vessels().stream().map(DeploymentProblem.Vessel::imoNumber)
                    .collect(Collectors.toSet());
            Set<String> tradeCodes = problem.trades().stream().map(DeploymentProblem.Trade::code)
                    .collect(Collectors.toSet());
            return new Rules(periods::contains, "is not a requested period",
                    byKey(vessels.stream().filter(v -> vesselNumbers.contains(v.imoNumber())).toList(),
                            VesselView::imoNumber),
                    byKey(trades.stream().filter(t -> tradeCodes.contains(t.code())).toList(), TradeView::code),
                    false);
        }

        private static <T> Map<String, T> byKey(List<T> items, Function<T, String> key) {
            Map<String, T> map = new HashMap<>();
            for (T item : items) {
                map.put(key.apply(item), item);
            }
            return map;
        }
    }

    /**
     * @param assignments every candidate in order, checked, when there are no violations; also the ones with
     *     zero voyages, which the writer does not store
     */
    record Outcome(List<CheckedAssignment> assignments, List<Violation> violations) {

        boolean isValid() {
            return violations.isEmpty();
        }
    }

    static Outcome check(List<Candidate> candidates, Rules rules) {
        List<Violation> violations = new ArrayList<>();
        List<CheckedAssignment> checked = new ArrayList<>(candidates.size());
        List<Integer> checkedIndex = new ArrayList<>(candidates.size());
        Map<String, Integer> firstIndexOfKey = new HashMap<>();
        for (int i = 0; i < candidates.size(); i++) {
            String at = "assignments[" + i + "]";
            Candidate candidate = candidates.get(i);
            if (candidate == null) {
                violations.add(Violation.at(at, "must not be null"));
                continue;
            }
            Period period = candidate.period();
            if (period == null) {
                violations.add(Violation.at(at + ".period", "is required"));
            } else if (!rules.periodAllowed().test(period)) {
                violations.add(Violation.at(at + ".period", rules.periodMessage()));
                period = null;
            }
            VesselView vessel = vessel(candidate.vesselImoNumber(), rules, at + ".vesselImoNumber", violations);
            TradeView trade = trade(candidate.tradeCode(), rules, at + ".tradeCode", violations);
            BigDecimal voyages = voyages(candidate.voyages(), rules, at + ".voyages", violations);
            if (period == null || vessel == null || trade == null) {
                continue;
            }
            String key = period + "/" + vessel.imoNumber() + "/" + trade.code();
            Integer first = firstIndexOfKey.putIfAbsent(key, i);
            if (first != null) {
                violations.add(Violation.at(at, "repeats assignments[" + first + "]"));
                continue;
            }
            if (voyages != null) {
                checked.add(new CheckedAssignment(period, vessel, trade, voyages));
                checkedIndex.add(i);
            }
        }
        violations.addAll(daysPerVesselAndMonth(checked, checkedIndex));
        return violations.isEmpty() ? new Outcome(List.copyOf(checked), List.of()) : new Outcome(List.of(), violations);
    }

    /** INV-D1: one violation per assignment of each (month, vessel) that would sail more days than the month has. */
    private static List<Violation> daysPerVesselAndMonth(List<CheckedAssignment> checked, List<Integer> index) {
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        Map<String, BigDecimal> days = new HashMap<>();
        for (int k = 0; k < checked.size(); k++) {
            CheckedAssignment assignment = checked.get(k);
            String key = assignment.period() + "/" + assignment.vessel().imoNumber();
            groups.computeIfAbsent(key, _ -> new ArrayList<>()).add(k);
            days.merge(key, assignment.days(), BigDecimal::add);
        }
        List<Violation> violations = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> group : groups.entrySet()) {
            CheckedAssignment first = checked.get(group.getValue().getFirst());
            int available = first.period().lengthOfMonth();
            BigDecimal used = days.get(group.getKey());
            if (used.compareTo(BigDecimal.valueOf(available)) <= 0) {
                continue;
            }
            String message = "INV-D1: vessel " + first.vessel().imoNumber() + " would sail "
                    + used.setScale(VOYAGES_SCALE).toPlainString() + " days in " + first.period() + ", which has "
                    + available + " days";
            for (int k : group.getValue()) {
                violations.add(Violation.at("assignments[" + index.get(k) + "].voyages", message));
            }
        }
        return violations;
    }

    private static VesselView vessel(String imoNumber, Rules rules, String at, List<Violation> violations) {
        if (imoNumber == null || imoNumber.isBlank()) {
            violations.add(Violation.at(at, "is required"));
            return null;
        }
        VesselView vessel = rules.vessels().get(imoNumber);
        if (vessel == null) {
            violations.add(Violation.at(at, "Unknown vessel"));
            return null;
        }
        if (!vessel.active()) {
            violations.add(Violation.at(at, "Vessel " + vessel.imoNumber() + " is inactive"));
            return null;
        }
        return vessel;
    }

    private static TradeView trade(String code, Rules rules, String at, List<Violation> violations) {
        if (code == null || code.isBlank()) {
            violations.add(Violation.at(at, "is required"));
            return null;
        }
        TradeView trade = rules.trades().get(code);
        if (trade == null) {
            violations.add(Violation.at(at, "Unknown trade"));
            return null;
        }
        if (!trade.active()) {
            violations.add(Violation.at(at, "Trade " + trade.code() + " is inactive"));
            return null;
        }
        if (trade.roundVoyageDays() == null) {
            violations.add(Violation.at(at, "Trade " + trade.code() + " has no round-voyage days and cannot be deployed"));
            return null;
        }
        return trade;
    }

    private static BigDecimal voyages(BigDecimal voyages, Rules rules, String at, List<Violation> violations) {
        if (voyages == null) {
            violations.add(Violation.at(at, "is required"));
            return null;
        }
        if (voyages.signum() < 0 || (voyages.signum() == 0 && !rules.zeroVoyagesAllowed())) {
            violations.add(Violation.at(at, rules.zeroVoyagesAllowed() ? "must not be negative" : "must be greater than 0"));
            return null;
        }
        BigDecimal stripped = voyages.stripTrailingZeros();
        if (Math.max(stripped.scale(), 0) > VOYAGES_SCALE) {
            violations.add(Violation.at(at, "must have at most " + VOYAGES_SCALE + " decimals"));
            return null;
        }
        if (stripped.precision() - stripped.scale() > VOYAGES_INTEGER_DIGITS) {
            violations.add(Violation.at(at, "must be less than 10000"));
            return null;
        }
        return voyages;
    }

    /** An assignment that passed the checks. */
    record CheckedAssignment(Period period, VesselView vessel, TradeView trade, BigDecimal voyages) {

        CheckedAssignment {
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(vessel, "vessel");
            Objects.requireNonNull(trade, "trade");
            Objects.requireNonNull(voyages, "voyages");
        }

        /** {@code voyages × vessel.capacityCeu}, exact. */
        BigDecimal capacityCeu() {
            return voyages.multiply(BigDecimal.valueOf(vessel.capacityCeu()));
        }

        /** {@code voyages × trade.roundVoyageDays}, exact (INV-D1). */
        BigDecimal days() {
            return voyages.multiply(BigDecimal.valueOf(trade.roundVoyageDays()));
        }
    }
}
