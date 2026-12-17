package com.example.bpp.masterdata.internal.persistence;

import com.example.bpp.masterdata.internal.domain.FxRateSet;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FxRateSetRepository extends JpaRepository<FxRateSet, Long> {

    List<FxRateSet> findAllByOrderByCodeAsc();

    Optional<FxRateSet> findByCode(String code);

    boolean existsByCode(String code);

    /** {@code select ... for update}: serializes rate changes and locking of one set (INV-M1). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from FxRateSet s where s.id = :id")
    Optional<FxRateSet> findByIdForUpdate(@Param("id") long id);
}
