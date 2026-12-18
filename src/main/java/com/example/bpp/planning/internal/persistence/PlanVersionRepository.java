package com.example.bpp.planning.internal.persistence;

import com.example.bpp.planning.PlanVersionStatus;
import com.example.bpp.planning.internal.domain.PlanVersion;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlanVersionRepository extends JpaRepository<PlanVersion, Long> {

    List<PlanVersion> findAllByOrderByCreatedAtDescIdDesc();

    List<PlanVersion> findByFiscalYearOrderByCreatedAtDescIdDesc(int fiscalYear);

    List<PlanVersion> findByStatusOrderByCreatedAtDescIdDesc(PlanVersionStatus status);

    List<PlanVersion> findByFiscalYearAndStatusOrderByCreatedAtDescIdDesc(int fiscalYear, PlanVersionStatus status);

    boolean existsByCode(String code);

    /** Codes of the versions copied from {@code baseVersionId}, ordered by code. */
    @Query("select v.code from PlanVersion v where v.baseVersionId = :baseVersionId order by v.code")
    List<String> findCodesByBaseVersionId(@Param("baseVersionId") long baseVersionId);

    /**
     * {@code select ... for update}: serializes line changes, confirmation and deletion of one version,
     * so a version cannot be confirmed while its lines are being written (INV-P1).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from PlanVersion v where v.id = :id")
    Optional<PlanVersion> findByIdForUpdate(@Param("id") long id);

    /**
     * {@code select ... for share}: the base of a copy (INV-P8). Conflicts with the lock of
     * {@link #findByIdForUpdate} only, so copies of one base run side by side, but a copy and the deletion
     * of its base happen one after the other: a deletion that commits first leaves nothing to copy, and a
     * copy that commits first is seen by the deletion as a version based on it.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select v from PlanVersion v where v.id = :id")
    Optional<PlanVersion> findByIdForShare(@Param("id") long id);
}
