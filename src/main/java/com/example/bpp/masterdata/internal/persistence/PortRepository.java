package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.Port;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PortRepository extends JpaRepository<Port, Long> {

    List<Port> findAllByOrderByUnlocodeAsc();

    Optional<Port> findByUnlocode(String unlocode);

    boolean existsByUnlocode(String unlocode);
}
