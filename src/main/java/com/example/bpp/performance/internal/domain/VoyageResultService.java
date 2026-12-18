package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.VesselView;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.performance.internal.persistence.VoyageResultRepository;
import com.example.bpp.performance.internal.persistence.VoyageResultRepository.AccountSum;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.FxRateMissingException;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Precision;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import com.example.bpp.voyage.VoyageView;
import com.example.bpp.voyage.Voyages;
import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The estimate and actual result of a voyage ({@code getVoyageResult}, {@code docs/02-domain-model.md}
 * section 6). Money is converted to USD with the FX rate set of the requested plan version and the rates
 * of the departure month, for the estimate and the actual alike.
 */
@Service
@Transactional(readOnly = true)
public class VoyageResultService {

    private final Voyages voyages;
    private final Vessels vessels;
    private final PlanVersions planVersions;
    private final Accounts accounts;
    private final VoyageResultRepository sums;

    VoyageResultService(Voyages voyages, Vessels vessels, PlanVersions planVersions, Accounts accounts,
            VoyageResultRepository sums) {
        this.voyages = voyages;
        this.vessels = vessels;
        this.planVersions = planVersions;
        this.accounts = accounts;
        this.sums = sums;
    }

    /**
     * @throws NotFoundException when the voyage does not exist
     * @throws ValidationFailedException at {@code planVersionId} when the plan version does not exist
     * @throws FxRateMissingException when a non-USD estimate or actual line has no rate for the departure
     *     month, one error per currency
     */
    public VoyageResult result(long voyageId, long planVersionId) {
        VoyageView voyage = voyages.findById(voyageId).orElseThrow(() -> new NotFoundException("Voyage", voyageId));
        PlanVersionView version = planVersions.findById(planVersionId).orElseThrow(
                () -> ValidationFailedException.at("planVersionId", "Unknown plan version " + planVersionId));
        Period departure = Period.containing(voyage.departureDate());
        List<AccountSum> estimate = sums.estimate(voyageId, version.fxRateSetId(), departure);
        List<AccountSum> actual = sums.actual(voyageId, version.fxRateSetId(), departure);
        TreeSet<String> missing = Stream.concat(estimate.stream(), actual.stream())
                .flatMap(sum -> sum.missingCurrencies().stream())
                .collect(Collectors.toCollection(TreeSet::new));
        if (!missing.isEmpty()) {
            List<Violation> errors = missing.stream()
                    .map(currency -> Violation.of("No FX rate for " + currency + " in " + departure))
                    .toList();
            throw new FxRateMissingException("Plan version " + version.code()
                    + " has no FX rate for some lines of voyage " + voyage.voyageNo() + "; no figures are given", errors);
        }
        Map<String, AccountView> accountsByCode = accounts.list().stream()
                .collect(Collectors.toMap(AccountView::code, Function.identity()));
        int capacity = vessels.findById(voyage.vesselId()).map(VesselView::capacityCeu).orElseThrow();
        return new VoyageResult(voyageId, figures(estimate, accountsByCode, voyage, capacity),
                figures(actual, accountsByCode, voyage, capacity));
    }

    /** Accounts without lines count as zero; only a zero denominator gives {@code null} (INV-K1). */
    static VoyageFigures figures(List<AccountSum> sums, Map<String, AccountView> accountsByCode, VoyageView voyage,
            int capacityCeu) {
        Money revenue = Money.zero(Money.USD);
        Money voyageCost = Money.zero(Money.USD);
        Money vesselCost = Money.zero(Money.USD);
        BigDecimal volume = BigDecimal.ZERO;
        BigDecimal daysLine = null;
        for (AccountSum sum : sums) {
            AccountView account = accountsByCode.get(sum.accountCode());
            switch (account.type()) {
                case REVENUE -> revenue = revenue.plus(Money.usd(sum.value()));
                case COST -> {
                    switch (account.costClass()) {
                        case VOYAGE -> voyageCost = voyageCost.plus(Money.usd(sum.value()));
                        case VESSEL -> vesselCost = vesselCost.plus(Money.usd(sum.value()));
                    }
                }
                case VOLUME -> volume = volume.add(sum.value());
                case DAYS -> daysLine = sum.value();
                case CAPACITY -> {
                    // A voyage's utilization uses the vessel capacity, not a CAP_CEU line.
                }
            }
        }
        Money result = revenue.minus(voyageCost).minus(vesselCost);
        BigDecimal days = daysLine != null ? daysLine
                : BigDecimal.valueOf(ChronoUnit.DAYS.between(voyage.departureDate(), voyage.arrivalDate()));
        return new VoyageFigures(revenue, voyageCost, vesselCost, result, days,
                Precision.PER_UNIT.divide(result.amount(), days).orElse(null),
                Precision.PER_UNIT.divide(revenue.minus(voyageCost).amount(), days).orElse(null),
                Precision.RATIO.divide(volume, BigDecimal.valueOf(capacityCeu)).orElse(null));
    }
}
