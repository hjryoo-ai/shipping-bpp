package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.PortView;
import com.example.bpp.masterdata.Ports;
import com.example.bpp.masterdata.internal.persistence.PortRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class PortService implements Ports {

    private final PortRepository repository;

    PortService(PortRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<PortView> findById(long id) {
        return repository.findById(id).map(Port::toView);
    }

    @Override
    public Optional<PortView> findByUnlocode(String unlocode) {
        return repository.findByUnlocode(unlocode).map(Port::toView);
    }
}
