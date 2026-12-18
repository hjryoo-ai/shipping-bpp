package com.example.bpp.integration.internal.persistence;

import static com.example.bpp.integration.internal.persistence.Timestamps.instant;
import static com.example.bpp.integration.internal.persistence.Timestamps.utc;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.LoadBatchView;
import com.example.bpp.integration.internal.domain.LoadStatus;
import com.example.bpp.integration.internal.domain.SourceSystem;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for {@code load_batch}. Joins the caller's transaction when there is one. */
@Repository
public class LoadBatchRepository {

    private static final String COLUMNS = """
            id, source_system, feed, status, received_count, applied_count, skipped_count, rejected_count,
            control_count, control_total, staged_total, job_id, started_at, finished_at""";

    private final JdbcClient jdbc;

    LoadBatchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A new batch in {@code RECEIVING}. */
    public long insertReceiving(SourceSystem source, Feed feed, UUID jobId, Instant startedAt) {
        return jdbc.sql("""
                        insert into load_batch (source_system, feed, status, job_id, started_at)
                        values (:source, :feed, 'RECEIVING', :jobId, :startedAt)
                        returning id
                        """)
                .param("source", source.name())
                .param("feed", feed.name())
                .param("jobId", jobId)
                .param("startedAt", utc(startedAt))
                .query(Long.class)
                .single();
    }

    /** {@code RECEIVING} to {@code STAGED} with the received figures and the control values. */
    public boolean markStaged(long id, int receivedCount, int rejectedCount, Integer controlCount,
            BigDecimal controlTotal, BigDecimal stagedTotal) {
        return jdbc.sql("""
                        update load_batch
                        set status = 'STAGED', received_count = :receivedCount, rejected_count = :rejectedCount,
                            control_count = :controlCount, control_total = :controlTotal, staged_total = :stagedTotal
                        where id = :id and status = 'RECEIVING'
                        """)
                .param("id", id)
                .param("receivedCount", receivedCount)
                .param("rejectedCount", rejectedCount)
                .param("controlCount", controlCount)
                .param("controlTotal", controlTotal)
                .param("stagedTotal", stagedTotal)
                .update() == 1;
    }

    public void addCounts(long id, int applied, int skipped, int rejected) {
        jdbc.sql("""
                        update load_batch
                        set applied_count = applied_count + :applied, skipped_count = skipped_count + :skipped,
                            rejected_count = rejected_count + :rejected
                        where id = :id
                        """)
                .param("id", id)
                .param("applied", applied)
                .param("skipped", skipped)
                .param("rejected", rejected)
                .update();
    }

    /** An unfinished batch ({@code RECEIVING} or {@code STAGED}) becomes {@code status}. False when already finished. */
    public boolean finish(long id, LoadStatus status, Instant finishedAt) {
        if (!status.isFinished()) {
            throw new IllegalArgumentException("Not a final status: " + status);
        }
        return jdbc.sql("""
                        update load_batch set status = :status, finished_at = :finishedAt
                        where id = :id and status in ('RECEIVING', 'STAGED')
                        """)
                .param("id", id)
                .param("status", status.name())
                .param("finishedAt", utc(finishedAt))
                .update() == 1;
    }

    /** Every {@code RECEIVING} or {@code STAGED} batch becomes {@code FAILED}. Returns how many. */
    public int failAllUnfinished(Instant finishedAt) {
        return jdbc.sql("""
                        update load_batch set status = 'FAILED', finished_at = :finishedAt
                        where status in ('RECEIVING', 'STAGED')
                        """)
                .param("finishedAt", utc(finishedAt))
                .update();
    }

    public Optional<LoadBatchView> find(long id) {
        return jdbc.sql("select " + COLUMNS + " from load_batch where id = :id")
                .param("id", id)
                .query(LoadBatchRepository::toView)
                .optional();
    }

    /** Newest first: {@code started_at} descending, then {@code id} descending. */
    public List<LoadBatchView> findPage(SourceSystem source, LoadStatus status, int limit, long offset) {
        Filter filter = Filter.of(source, status);
        return filter.bind(jdbc.sql("select " + COLUMNS + " from load_batch" + filter.where()
                                + " order by started_at desc, id desc limit :limit offset :offset")
                        .param("limit", limit)
                        .param("offset", offset))
                .query(LoadBatchRepository::toView)
                .list();
    }

    public long count(SourceSystem source, LoadStatus status) {
        Filter filter = Filter.of(source, status);
        return filter.bind(jdbc.sql("select count(*) from load_batch" + filter.where())).query(Long.class).single();
    }

    /**
     * Whether any batch is in one of {@code statuses}, for example {@code RECEIVING}, {@code STAGED} or
     * {@code RECON_FAILED} for the month-end close precondition (M5).
     */
    public boolean existsWithStatusIn(List<LoadStatus> statuses) {
        return jdbc.sql("select exists (select 1 from load_batch where status in (:statuses))")
                .param("statuses", statuses.stream().map(Enum::name).toList())
                .query(Boolean.class)
                .single();
    }

    /**
     * The batches that block a month-end close (INV-C4), by id: {@code RECEIVING} and {@code STAGED}, and
     * {@code RECON_FAILED} without an {@code APPLIED} batch of the same source and feed with a greater id.
     */
    public List<LoadBatchView> findBlockingClose() {
        return jdbc.sql("select " + COLUMNS + """
                         from load_batch b
                        where b.status in ('RECEIVING', 'STAGED')
                           or (b.status = 'RECON_FAILED'
                               and not exists (select 1 from load_batch later
                                               where later.source_system = b.source_system
                                                 and later.feed = b.feed
                                                 and later.status = 'APPLIED'
                                                 and later.id > b.id))
                        order by b.id
                        """)
                .query(LoadBatchRepository::toView)
                .list();
    }

    private static LoadBatchView toView(ResultSet rs, int rowNum) throws SQLException {
        return new LoadBatchView(
                rs.getLong("id"),
                SourceSystem.valueOf(rs.getString("source_system")),
                Feed.valueOf(rs.getString("feed")),
                LoadStatus.valueOf(rs.getString("status")),
                rs.getInt("received_count"),
                rs.getInt("applied_count"),
                rs.getInt("skipped_count"),
                rs.getInt("rejected_count"),
                rs.getObject("control_count", Integer.class),
                rs.getBigDecimal("control_total"),
                rs.getBigDecimal("staged_total"),
                rs.getObject("job_id", UUID.class),
                instant(rs, "started_at"),
                instant(rs, "finished_at"));
    }

    private record Filter(String where, List<Object[]> params) {

        static Filter of(SourceSystem source, LoadStatus status) {
            List<String> conditions = new ArrayList<>();
            List<Object[]> params = new ArrayList<>();
            if (source != null) {
                conditions.add("source_system = :source");
                params.add(new Object[] {"source", source.name()});
            }
            if (status != null) {
                conditions.add("status = :status");
                params.add(new Object[] {"status", status.name()});
            }
            return new Filter(conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions), params);
        }

        JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec) {
            JdbcClient.StatementSpec bound = spec;
            for (Object[] param : params) {
                bound = bound.param((String) param[0], param[1]);
            }
            return bound;
        }
    }
}
