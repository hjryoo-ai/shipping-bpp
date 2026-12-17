package com.example.bpp.planning.internal.persistence;

import com.example.bpp.planning.internal.domain.PlanLine;
import com.example.bpp.shared.Period;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Reads plan lines. Writes go through {@link PlanLineBatchRepository}. */
public interface PlanLineRepository extends JpaRepository<PlanLine, Long> {

    List<PlanLine> findByPlanVersionId(long planVersionId);

    @Query("select l from PlanLine l where l.planVersionId = :versionId and l.period = :period")
    List<PlanLine> findByPlanVersionIdAndPeriod(@Param("versionId") long planVersionId, @Param("period") Period period);

    List<PlanLine> findByPlanVersionIdAndTradeId(long planVersionId, long tradeId);

    @Query("select l from PlanLine l where l.planVersionId = :versionId and l.period = :period and l.tradeId = :tradeId")
    List<PlanLine> findByPlanVersionIdAndPeriodAndTradeId(
            @Param("versionId") long planVersionId, @Param("period") Period period, @Param("tradeId") long tradeId);

    long countByPlanVersionId(long planVersionId);
}
