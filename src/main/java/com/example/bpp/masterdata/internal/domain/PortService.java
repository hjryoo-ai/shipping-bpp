package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.NewPort;
import com.example.bpp.masterdata.PortView;
import com.example.bpp.masterdata.Ports;
import com.example.bpp.masterdata.internal.persistence.PortRepository;
import com.example.bpp.shared.ValidationFailedException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class PortService implements Ports {

    private static final Pattern UNLOCODE = Pattern.compile("^[A-Z]{2}[A-Z0-9]{3}$");

    private final PortRepository repository;

    PortService(PortRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<PortView> list() {
        return repository.findAllByOrderByUnlocodeAsc().stream().map(Port::toView).toList();
    }

    @Override
    public Optional<PortView> findById(long id) {
        return repository.findById(id).map(Port::toView);
    }

    @Override
    public Optional<PortView> findByUnlocode(String unlocode) {
        return repository.findByUnlocode(unlocode).map(Port::toView);
    }

    @Override
    public List<PortView> findByIds(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return repository.findAllById(ids).stream().map(Port::toView).toList();
    }

    @Override
    @Transactional
    public PortView create(NewPort port) {
        Checks checks = new Checks();
        checks.require(UNLOCODE.matcher(port.unlocode()).matches(), "unlocode",
                "must be two letters followed by three letters or digits");
        checks.text(port.name(), 100, "name");
        checks.throwIfAny();
        if (repository.existsByUnlocode(port.unlocode())) {
            throw duplicate(port.unlocode());
        }
        try {
            return repository.saveAndFlush(new Port(port.unlocode(), port.name())).toView();
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolations.violates(e, "uq_port_unlocode")) {
                throw duplicate(port.unlocode());
            }
            throw e;
        }
    }

    private static ValidationFailedException duplicate(String unlocode) {
        return ValidationFailedException.at("unlocode", "A port with UN/LOCODE " + unlocode + " already exists");
    }
}
