package com.example.bpp.deployment.internal.persistence;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL on {@code deployment_assignment}, the deployment module's only table. Joins the caller's transaction.
 * Vessels and trades are referenced by id only; their codes come from the masterdata API.
 */
@Repository
public class DeploymentAssignmentRepository {

    private static final String COLUMNS = "period, vessel_id, trade_id, voyages, capacity_ceu, source";

    private final JdbcClient jdbc;

    DeploymentAssignmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One stored assignment. {@code source} is {@code MANUAL} or {@code OPTIMIZER}. */
    public record AssignmentRow(Period period, long vesselId, long tradeId, BigDecimal voyages, BigDecimal capacityCeu,
            String source) {

        public AssignmentRow {
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(voyages, "voyages");
            Objects.requireNonNull(capacityCeu, "capacityCeu");
            Objects.requireNonNull(source, "source");
        }
    }

    /** The assignments of a version; of one month when {@code period} is given. */
    public List<AssignmentRow> find(long planVersionId, Period period) {
        if (period == null) {
            return jdbc.sql("select " + COLUMNS + " from deployment_assignment where plan_version_id = :versionId")
                    .param("versionId", planVersionId)
                    .query(DeploymentAssignmentRepository::row)
                    .list();
        }
        return findInPeriods(planVersionId, List.of(period));
    }

    public List<AssignmentRow> findInPeriods(long planVersionId, Collection<Period> periods) {
        if (periods.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select " + COLUMNS
                        + " from deployment_assignment where plan_version_id = :versionId and period in (:periods)")
                .param("versionId", planVersionId)
                .param("periods", firstDays(periods))
                .query(DeploymentAssignmentRepository::row)
                .list();
    }

    /** Deletes every assignment of the given months; returns the number of rows. */
    public int deleteInPeriods(long planVersionId, Collection<Period> periods) {
        if (periods.isEmpty()) {
            return 0;
        }
        return jdbc.sql("delete from deployment_assignment where plan_version_id = :versionId and period in (:periods)")
                .param("versionId", planVersionId)
                .param("periods", firstDays(periods))
                .update();
    }

    /** Inserts rows in one JDBC batch. Keys must be new. */
    public void insert(long planVersionId, List<AssignmentRow> rows, String actor, Instant now) {
        if (rows.isEmpty()) {
            return;
        }
        var batch = jdbc.sql("""
                        insert into deployment_assignment
                            (plan_version_id, period, vessel_id, trade_id, voyages, capacity_ceu, source, updated_by, updated_at)
                        values (:versionId, :period, :vesselId, :tradeId, :voyages, :capacityCeu, :source, :actor, :now)
                        """)
                .batch();
        OffsetDateTime at = utc(now);
        for (AssignmentRow row : rows) {
            batch = batch.entry(entry -> entry
                    .param("versionId", planVersionId)
                    .param("period", row.period().firstDay())
                    .param("vesselId", row.vesselId())
                    .param("tradeId", row.tradeId())
                    .param("voyages", row.voyages())
                    .param("capacityCeu", row.capacityCeu())
                    .param("source", row.source())
                    .param("actor", actor)
                    .param("now", at));
        }
        batch.update();
    }

    /** Copies every assignment of one version to another in one statement; returns the number of rows (INV-P8). */
    public int copy(long fromVersionId, long toVersionId, String actor, Instant now) {
        return jdbc.sql("""
                        insert into deployment_assignment
                            (plan_version_id, period, vessel_id, trade_id, voyages, capacity_ceu, source, updated_by, updated_at)
                        select :toVersionId, period, vessel_id, trade_id, voyages, capacity_ceu, source, :actor, :now
                        from deployment_assignment
                        where plan_version_id = :fromVersionId
                        """)
                .param("toVersionId", toVersionId)
                .param("fromVersionId", fromVersionId)
                .param("actor", actor)
                .param("now", utc(now))
                .update();
    }

    private static AssignmentRow row(ResultSet rs, int rowNum) throws SQLException {
        return new AssignmentRow(Period.ofFirstDay(rs.getObject("period", LocalDate.class)), rs.getLong("vessel_id"),
                rs.getLong("trade_id"), rs.getBigDecimal("voyages"), rs.getBigDecimal("capacity_ceu"),
                rs.getString("source"));
    }

    private static List<LocalDate> firstDays(Collection<Period> periods) {
        return periods.stream().map(Period::firstDay).toList();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
