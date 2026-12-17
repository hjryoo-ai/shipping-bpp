package com.example.bpp.planning.internal.domain;

import com.example.bpp.planning.internal.persistence.PlanLineBatchRepository;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The one place that writes {@code plan_line}. Callers hold the version's row lock and have checked
 * that it is a {@code DRAFT} (INV-P1) and that the changes keep INV-P2 to INV-P5. Joins the caller's
 * transaction.
 */
@Component
class PlanLineWriter {

    private final PlanLineBatchRepository sql;
    private final Clock clock;

    PlanLineWriter(PlanLineBatchRepository sql, Clock clock) {
        this.sql = sql;
        this.clock = clock;
    }

    /** Applies checked changes in batches. */
    void apply(long planVersionId, List<LineChange> changes, String actor) {
        sql.apply(planVersionId, changes, actor, clock.instant());
    }

    /** Copies every line of one version to another; returns the number of lines. */
    int copy(long fromVersionId, long toVersionId, String actor) {
        return sql.copy(fromVersionId, toVersionId, actor, clock.instant());
    }
}
