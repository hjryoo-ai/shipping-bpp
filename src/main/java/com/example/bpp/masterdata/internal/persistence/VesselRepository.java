package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.Vessel;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VesselRepository extends JpaRepository<Vessel, Long> {

    List<Vessel> findAllByOrderByImoNumberAsc();

    Optional<Vessel> findByImoNumber(String imoNumber);

    boolean existsByImoNumber(String imoNumber);
}
