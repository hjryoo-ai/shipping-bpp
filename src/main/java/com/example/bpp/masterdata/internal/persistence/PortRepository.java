package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.Port;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PortRepository extends JpaRepository<Port, Long> {

    Optional<Port> findByUnlocode(String unlocode);
}
