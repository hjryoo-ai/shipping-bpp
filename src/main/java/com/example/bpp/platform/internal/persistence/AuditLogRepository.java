package com.example.bpp.platform.internal.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** SQL for the {@code audit_log} table. Joins the caller's transaction when there is one. */
@Repository
public class AuditLogRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AuditLogRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void insert(Instant occurredAt, String actor, String action, String entityType, String entityId,
            Map<String, ?> detail) {
        jdbc.sql("""
                        insert into audit_log (occurred_at, actor, action, entity_type, entity_id, detail)
                        values (:occurredAt, :actor, :action, :entityType, :entityId, cast(:detail as jsonb))
                        """)
                .param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
                .param("actor", actor)
                .param("action", action)
                .param("entityType", entityType)
                .param("entityId", entityId)
                .param("detail", json.writeValueAsString(detail))
                .update();
    }
}
