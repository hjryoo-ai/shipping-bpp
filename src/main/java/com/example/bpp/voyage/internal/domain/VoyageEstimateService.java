package com.example.bpp.voyage.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.masterdata.FuelPrices;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.voyage.BunkerConsumption;
import com.example.bpp.voyage.EstimateLineInput;
import com.example.bpp.voyage.VoyageEstimates;
import com.example.bpp.voyage.VoyageStatus;
import com.example.bpp.voyage.internal.domain.EstimateChecks.CheckedLine;
import com.example.bpp.voyage.internal.persistence.VoyageEstimateRepository;
import com.example.bpp.voyage.internal.persistence.VoyageEstimateRepository.EstimateWrite;
import com.example.bpp.voyage.internal.persistence.VoyageRepository;
import com.example.bpp.voyage.internal.persistence.VoyageRepository.VoyageRow;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class VoyageEstimateService implements VoyageEstimates {

    private final VoyageRepository voyages;
    private final VoyageEstimateRepository estimates;
    private final Accounts accounts;
    private final FuelPrices fuelPrices;
    private final Clock clock;

    VoyageEstimateService(VoyageRepository voyages, VoyageEstimateRepository estimates, Accounts accounts,
            FuelPrices fuelPrices, Clock clock) {
        this.voyages = voyages;
        this.estimates = estimates;
        this.accounts = accounts;
        this.fuelPrices = fuelPrices;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void replace(long voyageId, List<EstimateLineInput> lines, BunkerConsumption bunker, String actor) {
        // The row lock keeps a status change by voyage ingestion and another estimate out until commit.
        VoyageRow voyage = voyages.findByIdForUpdate(voyageId).orElseThrow(() -> new NotFoundException("Voyage", voyageId));
        if (voyage.status() == VoyageStatus.CANCELLED) {
            throw ValidationFailedException.at("voyageId",
                    "Voyage " + voyage.voyageNo() + " is CANCELLED; its estimate cannot be changed");
        }
        Map<String, AccountView> accountsByCode = accounts.list().stream()
                .collect(Collectors.toMap(AccountView::code, Function.identity()));
        Period departure = Period.containing(voyage.departureDate());
        List<CheckedLine> checked = EstimateChecks.check(lines, bunker, accountsByCode, departure,
                (period, grade) -> fuelPrices.find(period, grade).map(FuelPriceView::priceUsdPerTon));
        List<EstimateWrite> writes = checked.stream()
                .map(line -> new EstimateWrite(line.account().id(), line.value().number(), LineValue.currencyOf(line.value())))
                .toList();
        estimates.replace(voyageId, writes, actor, clock.instant());
    }
}
