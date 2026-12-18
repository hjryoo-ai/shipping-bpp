package com.example.bpp.performance.internal.persistence;

import com.example.bpp.performance.internal.domain.CloseStatus;
import com.example.bpp.shared.Period;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for the {@code period_close} table. Joins the caller's transaction. */
@Repository
public class PeriodCloseRepository {

    private static final String COLUMNS = "period, status, plan_version_id, job_id, closed_by, closed_at";

    private final JdbcClient jdbc;

    PeriodCloseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Those of {@code periods} that are {@code CLOSING} or {@code CLOSED}, in month order. A month without a row is open. */
    public List<Period> findNotOpen(Collection<Period> periods) {
        if (periods.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select period from period_close where period in (:periods) order by period")
                .param("periods", periods.stream().map(Period::firstDay).toList())
                .query(LocalDate.class)
                .list()
                .stream()
                .map(Period::ofFirstDay)
                .toList();
    }

    /** The row of a month; empty when the month is open. */
    public Optional<CloseRow> find(Period period) {
        return jdbc.sql("select " + COLUMNS + " from period_close where period = :period")
                .param("period", period.firstDay())
                .query(PeriodCloseRepository::toRow)
                .optional();
    }

    /** The {@code CLOSED} months between {@code from} and {@code to} whose close compared with this version, in month order. */
    public List<Period> findClosed(long planVersionId, Period from, Period to) {
        return jdbc.sql("""
                        select period from period_close
                        where status = 'CLOSED' and plan_version_id = :planVersionId
                          and period between :fromPeriod and :toPeriod
                        order by period
                        """)
                .param("planVersionId", planVersionId)
                .param("fromPeriod", from.firstDay())
                .param("toPeriod", to.firstDay())
                .query(LocalDate.class)
                .list()
                .stream()
                .map(Period::ofFirstDay)
                .toList();
    }

    /** Whether a month other than {@code period} has a row, {@code CLOSING} or {@code CLOSED} (INV-C3, "마감 이력"). */
    public boolean existsOtherThan(Period period) {
        return jdbc.sql("select exists (select 1 from period_close where period <> :period)")
                .param("period", period.firstDay())
                .query(Boolean.class)
                .single();
    }

    /**
     * A {@code CLOSING} row. False, without an error, when the month already has a row: the insert waits
     * for a concurrent insert of the same month to finish and then does nothing.
     */
    public boolean insertClosing(Period period, long planVersionId, UUID jobId) {
        return jdbc.sql("""
                        insert into period_close (period, status, plan_version_id, job_id)
                        values (:period, 'CLOSING', :planVersionId, :jobId)
                        on conflict (period) do nothing
                        """)
                .param("period", period.firstDay())
                .param("planVersionId", planVersionId)
                .param("jobId", jobId)
                .update() == 1;
    }

    /** {@code select ... for update} of the {@code CLOSING} row of this job; empty when there is none. */
    public Optional<CloseRow> lockClosing(Period period, UUID jobId) {
        return jdbc.sql("select " + COLUMNS + """
                         from period_close
                        where period = :period and status = 'CLOSING' and job_id = :jobId
                        for update
                        """)
                .param("period", period.firstDay())
                .param("jobId", jobId)
                .query(PeriodCloseRepository::toRow)
                .optional();
    }

    /** {@code CLOSING} to {@code CLOSED}. False when the row is not {@code CLOSING}. */
    public boolean markClosed(Period period, String closedBy, Instant closedAt) {
        return jdbc.sql("""
                        update period_close set status = 'CLOSED', closed_by = :closedBy, closed_at = :closedAt
                        where period = :period and status = 'CLOSING'
                        """)
                .param("period", period.firstDay())
                .param("closedBy", closedBy)
                .param("closedAt", closedAt.atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    /** Deletes the {@code CLOSING} row of this job, reopening the month (INV-C6). Returns how many rows went. */
    public int deleteClosing(Period period, UUID jobId) {
        return jdbc.sql("delete from period_close where period = :period and status = 'CLOSING' and job_id = :jobId")
                .param("period", period.firstDay())
                .param("jobId", jobId)
                .update();
    }

    /** Deletes every {@code CLOSING} row, reopening those months. The months, in order. */
    public List<Period> deleteAllClosing() {
        return jdbc.sql("delete from period_close where status = 'CLOSING' returning period")
                .query(LocalDate.class)
                .list()
                .stream()
                .map(Period::ofFirstDay)
                .sorted()
                .toList();
    }

    private static CloseRow toRow(ResultSet rs, int rowNum) throws SQLException {
        OffsetDateTime closedAt = rs.getObject("closed_at", OffsetDateTime.class);
        return new CloseRow(
                Period.ofFirstDay(rs.getObject("period", LocalDate.class)),
                CloseStatus.valueOf(rs.getString("status")),
                rs.getLong("plan_version_id"),
                rs.getObject("job_id", UUID.class),
                rs.getString("closed_by"),
                closedAt == null ? null : closedAt.toInstant());
    }

    /**
     * A {@code period_close} row.
     *
     * @param jobId {@code null} when the row was not written by a close job
     * @param closedBy {@code null} unless {@code CLOSED}
     * @param closedAt {@code null} unless {@code CLOSED}
     */
    public record CloseRow(Period period, CloseStatus status, long planVersionId, UUID jobId, String closedBy,
            Instant closedAt) {}
}
