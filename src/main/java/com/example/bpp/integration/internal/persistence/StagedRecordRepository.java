package com.example.bpp.integration.internal.persistence;

import static com.example.bpp.integration.internal.persistence.Timestamps.utc;

import com.example.bpp.integration.internal.domain.RejectedRecordView;
import com.example.bpp.integration.internal.domain.StageStatus;
import com.example.bpp.integration.internal.domain.StagedRecord;
import com.example.bpp.shared.RejectReason;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for {@code stg_record}. Joins the caller's transaction. */
@Repository
public class StagedRecordRepository {

    /** A staged record waiting to be applied. */
    public record ReceivedRow(long id, String sourceKey, String payload) {}

    /** The result of applying one staged record. */
    public record Outcome(long id, StageStatus status, RejectReason rejectReason, String rejectDetail) {}

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate named;

    StagedRecordRepository(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /** One batched insert for the whole page. */
    public void insertAll(long loadBatchId, List<StagedRecord> records) {
        if (records.isEmpty()) {
            return;
        }
        SqlParameterSource[] rows = records.stream()
                .map(record -> new MapSqlParameterSource()
                        .addValue("loadBatchId", loadBatchId)
                        .addValue("sourceKey", record.sourceKey())
                        .addValue("sourceUpdatedAt", utc(record.sourceUpdatedAt()))
                        .addValue("payload", record.payload())
                        .addValue("status", record.status().name())
                        .addValue("rejectReason", record.rejectReason() == null ? null : record.rejectReason().name())
                        .addValue("rejectDetail", record.rejectDetail()))
                .toArray(SqlParameterSource[]::new);
        named.batchUpdate("""
                insert into stg_record (load_batch_id, source_key, source_updated_at, payload, status, reject_reason,
                                        reject_detail)
                values (:loadBatchId, :sourceKey, :sourceUpdatedAt, cast(:payload as jsonb), :status, :rejectReason,
                        :rejectDetail)
                """, rows);
    }

    /**
     * Up to {@code limit} {@code RECEIVED} records of a {@code STAGED} batch with an id above
     * {@code afterId}, by id. Keyset paging: rows change status while the batch is applied.
     */
    public List<ReceivedRow> findReceived(long loadBatchId, long afterId, int limit) {
        return jdbc.sql("""
                        select r.id, r.source_key, r.payload::text as payload
                        from stg_record r
                        join load_batch b on b.id = r.load_batch_id
                        where r.load_batch_id = :loadBatchId and b.status = 'STAGED'
                          and r.status = 'RECEIVED' and r.id > :afterId
                        order by r.id
                        limit :limit
                        """)
                .param("loadBatchId", loadBatchId)
                .param("afterId", afterId)
                .param("limit", limit)
                .query((rs, rowNum) -> new ReceivedRow(rs.getLong("id"), rs.getString("source_key"),
                        rs.getString("payload")))
                .list();
    }

    /** One batched update for a chunk. Only {@code RECEIVED} rows change. */
    public void recordOutcomes(List<Outcome> outcomes) {
        if (outcomes.isEmpty()) {
            return;
        }
        SqlParameterSource[] rows = outcomes.stream()
                .map(outcome -> new MapSqlParameterSource()
                        .addValue("id", outcome.id())
                        .addValue("status", outcome.status().name())
                        .addValue("rejectReason", outcome.rejectReason() == null ? null : outcome.rejectReason().name())
                        .addValue("rejectDetail", outcome.rejectDetail()))
                .toArray(SqlParameterSource[]::new);
        named.batchUpdate("""
                update stg_record set status = :status, reject_reason = :rejectReason, reject_detail = :rejectDetail
                where id = :id and status = 'RECEIVED'
                """, rows);
    }

    public int countReceived(long loadBatchId) {
        return jdbc.sql("select count(*) from stg_record where load_batch_id = :loadBatchId and status = 'RECEIVED'")
                .param("loadBatchId", loadBatchId)
                .query(Integer.class)
                .single();
    }

    /** The first {@code limit} rejected records, in received order. */
    public List<RejectedRecordView> findRejected(long loadBatchId, int limit) {
        return jdbc.sql("""
                        select source_key, reject_reason, reject_detail from stg_record
                        where load_batch_id = :loadBatchId and status = 'REJECTED'
                        order by id
                        limit :limit
                        """)
                .param("loadBatchId", loadBatchId)
                .param("limit", limit)
                .query((rs, rowNum) -> new RejectedRecordView(rs.getString("source_key"),
                        RejectReason.valueOf(rs.getString("reject_reason")), rs.getString("reject_detail")))
                .list();
    }
}
