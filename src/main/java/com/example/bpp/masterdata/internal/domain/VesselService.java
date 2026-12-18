package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.NewVessel;
import com.example.bpp.masterdata.VesselView;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.masterdata.internal.persistence.VesselRepository;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.ValidationFailedException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class VesselService implements Vessels {

    private static final Pattern IMO_NUMBER = Pattern.compile("^[0-9]{7}$");

    private final VesselRepository repository;
    private final Clock clock;

    VesselService(VesselRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public List<VesselView> list() {
        return repository.findAllByOrderByImoNumberAsc().stream().map(Vessel::toView).toList();
    }

    @Override
    public Optional<VesselView> findById(long id) {
        return repository.findById(id).map(Vessel::toView);
    }

    @Override
    public Optional<VesselView> findByImoNumber(String imoNumber) {
        return repository.findByImoNumber(imoNumber).map(Vessel::toView);
    }

    @Override
    @Transactional
    public VesselView create(NewVessel vessel) {
        Checks checks = new Checks();
        checks.require(IMO_NUMBER.matcher(vessel.imoNumber()).matches(), "imoNumber", "must be seven digits");
        checks.text(vessel.name(), 100, "name");
        checks.require(vessel.capacityCeu() > 0, "capacityCeu", "must be greater than 0");
        checks.throwIfAny();
        if (repository.existsByImoNumber(vessel.imoNumber())) {
            throw duplicate(vessel.imoNumber());
        }
        try {
            return repository.saveAndFlush(new Vessel(
                            vessel.imoNumber(), vessel.name(), vessel.capacityCeu(), vessel.ownership(), clock.instant()))
                    .toView();
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolations.violates(e, "uq_vessel_imo")) {
                throw duplicate(vessel.imoNumber());
            }
            throw e;
        }
    }

    @Override
    @Transactional
    public void setActive(long id, boolean active) {
        Vessel vessel = repository.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Vessel", id));
        if (vessel.changeActive(active, clock.instant())) {
            repository.flush();
        }
    }

    private static ValidationFailedException duplicate(String imoNumber) {
        return ValidationFailedException.at("imoNumber", "A vessel with IMO number " + imoNumber + " already exists");
    }
}
