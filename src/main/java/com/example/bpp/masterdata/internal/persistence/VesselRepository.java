package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.Vessel;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VesselRepository extends JpaRepository<Vessel, Long> {

    List<Vessel> findAllByOrderByImoNumberAsc();

    Optional<Vessel> findByImoNumber(String imoNumber);

    boolean existsByImoNumber(String imoNumber);

    /** {@code select ... for update}: serializes changes of one vessel. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vessel v where v.id = :id")
    Optional<Vessel> findByIdForUpdate(@Param("id") long id);
}
