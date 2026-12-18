package com.example.bpp.voyage.internal.persistence;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for the {@code voyage_estimate_line} table. Joins the caller's transaction. */
@Repository
public class VoyageEstimateRepository {

    private final JdbcClient jdbc;

    VoyageEstimateRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Deletes every estimate line of the voyage and inserts {@code lines} in one JDBC batch. Accounts must be distinct. */
    public void replace(long voyageId, List<EstimateWrite> lines, String actor, Instant now) {
        jdbc.sql("delete from voyage_estimate_line where voyage_id = :voyageId").param("voyageId", voyageId).update();
        if (lines.isEmpty()) {
            return;
        }
        var batch = jdbc.sql("""
                        insert into voyage_estimate_line (voyage_id, account_id, value, currency, updated_by, updated_at)
                        values (:voyageId, :accountId, :value, :currency, :actor, :now)
                        """)
                .batch();
        OffsetDateTime at = now.atOffset(ZoneOffset.UTC);
        for (EstimateWrite line : lines) {
            batch = batch.entry(entry -> entry
                    .param("voyageId", voyageId)
                    .param("accountId", line.accountId())
                    .param("value", line.value())
                    .param("currency", line.currency(), Types.VARCHAR)
                    .param("actor", actor)
                    .param("now", at));
        }
        batch.update();
    }

    /** One estimate line to write; {@code currency} is {@code null} for a quantity. */
    public record EstimateWrite(long accountId, BigDecimal value, String currency) {}
}
