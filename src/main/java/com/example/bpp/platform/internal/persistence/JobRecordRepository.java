package com.example.bpp.platform.internal.persistence;

import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQL for the {@code job} table. Joins the caller's transaction when there is one. Not called
 * {@code JobRepository}: that bean name belongs to Spring Batch.
 */
@Repository
public class JobRecordRepository {

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ObjectReader resultReader;

    JobRecordRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        // Numbers in a stored result never come back as double.
        this.resultReader = json.readerFor(JSON_OBJECT).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    public void insertQueued(UUID id, JobType type, Map<String, ?> params, String requestedBy, Instant createdAt) {
        jdbc.sql("""
                        insert into job (id, type, status, params, requested_by, created_at)
                        values (:id, :type, 'QUEUED', cast(:params as jsonb), :requestedBy, :createdAt)
                        """)
                .param("id", id)
                .param("type", type.name())
                .param("params", json.writeValueAsString(params))
                .param("requestedBy", requestedBy)
                .param("createdAt", utc(createdAt))
                .update();
    }

    /** {@code QUEUED} to {@code RUNNING}. False when the job is not (or no longer) queued. */
    public boolean markRunning(UUID id, Instant startedAt) {
        return jdbc.sql("""
                        update job set status = 'RUNNING', started_at = :startedAt
                        where id = :id and status = 'QUEUED'
                        """)
                .param("id", id)
                .param("startedAt", utc(startedAt))
                .update() == 1;
    }

    /** @param result {@code null} for no result */
    public void markSucceeded(UUID id, Map<String, ?> result, Instant finishedAt) {
        jdbc.sql("""
                        update job set status = 'SUCCEEDED', result = cast(:result as jsonb), finished_at = :finishedAt
                        where id = :id
                        """)
                .param("id", id)
                .param("result", result == null ? null : json.writeValueAsString(result))
                .param("finishedAt", utc(finishedAt))
                .update();
    }

    public void markFailed(UUID id, String errorMessage, Instant finishedAt) {
        jdbc.sql("""
                        update job set status = 'FAILED', error_message = :errorMessage, finished_at = :finishedAt
                        where id = :id
                        """)
                .param("id", id)
                .param("errorMessage", errorMessage)
                .param("finishedAt", utc(finishedAt))
                .update();
    }

    /** Every {@code QUEUED} or {@code RUNNING} job becomes {@code FAILED}. Returns how many. */
    public int failAllUnfinished(String errorMessage, Instant finishedAt) {
        return jdbc.sql("""
                        update job set status = 'FAILED', error_message = :errorMessage, finished_at = :finishedAt
                        where status in ('QUEUED', 'RUNNING')
                        """)
                .param("errorMessage", errorMessage)
                .param("finishedAt", utc(finishedAt))
                .update();
    }

    public Optional<JobView> find(UUID id) {
        return jdbc.sql("""
                        select id, type, status, created_at, started_at, finished_at, error_message, result::text as result
                        from job where id = :id
                        """)
                .param("id", id)
                .query(this::toView)
                .optional();
    }

    private JobView toView(ResultSet rs, int rowNum) throws SQLException {
        String result = rs.getString("result");
        return new JobView(
                rs.getObject("id", UUID.class),
                JobType.valueOf(rs.getString("type")),
                JobStatus.valueOf(rs.getString("status")),
                instant(rs, "created_at"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"),
                rs.getString("error_message"),
                result == null ? null : resultReader.readValue(result));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
