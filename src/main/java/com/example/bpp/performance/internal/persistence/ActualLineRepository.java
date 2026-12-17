package com.example.bpp.performance.internal.persistence;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for the {@code actual_line} table. Joins the caller's transaction. */
@Repository
public class ActualLineRepository {

    /**
     * {@code docs/sql/actual-upsert.sql} without its comment lines, character for character
     * ({@code ActualUpsertSqlTests} compares them).
     */
    public static final String UPSERT = """
            insert into actual_line (period, trade_id, voyage_id, account_id, value, currency,
                                     source_system, source_key, source_updated_at, load_batch_id)
            values (:period, :tradeId, :voyageId, :accountId, :value, :currency,
                    :sourceSystem, :sourceKey, :sourceUpdatedAt, :loadBatchId)
            on conflict (source_system, source_key) do update
                set period            = excluded.period,
                    trade_id          = excluded.trade_id,
                    voyage_id         = excluded.voyage_id,
                    account_id        = excluded.account_id,
                    value             = excluded.value,
                    currency          = excluded.currency,
                    source_updated_at = excluded.source_updated_at,
                    load_batch_id     = excluded.load_batch_id,
                    updated_at        = now()
                where actual_line.source_updated_at < excluded.source_updated_at
            returning (xmax = 0) as inserted;
            """;

    private final JdbcClient jdbc;

    ActualLineRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The stored line of a source key with a row lock until the transaction ends. */
    public Optional<StoredLine> findBySourceForUpdate(String sourceSystem, String sourceKey) {
        return jdbc.sql("""
                        select id, period, source_updated_at from actual_line
                        where source_system = :sourceSystem and source_key = :sourceKey
                        for update
                        """)
                .param("sourceSystem", sourceSystem)
                .param("sourceKey", sourceKey)
                .query((rs, rowNum) -> new StoredLine(
                        rs.getLong("id"),
                        Period.ofFirstDay(rs.getObject("period", LocalDate.class)),
                        rs.getObject("source_updated_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /**
     * Runs the reference upsert.
     *
     * @return {@code true} inserted, {@code false} overwritten, empty when the stored line is as new or newer
     */
    public Optional<Boolean> upsert(LineWrite line) {
        return jdbc.sql(UPSERT)
                .param("period", line.period().firstDay())
                .param("tradeId", line.tradeId())
                .param("voyageId", line.voyageId(), Types.BIGINT)
                .param("accountId", line.accountId())
                .param("value", line.value())
                .param("currency", line.currency(), Types.VARCHAR)
                .param("sourceSystem", line.sourceSystem())
                .param("sourceKey", line.sourceKey())
                .param("sourceUpdatedAt", line.sourceUpdatedAt().atOffset(ZoneOffset.UTC))
                .param("loadBatchId", line.loadBatchId())
                .query(Boolean.class)
                .optional();
    }

    public void delete(long id) {
        jdbc.sql("delete from actual_line where id = :id").param("id", id).update();
    }

    /** A stored line as its source identity sees it. */
    public record StoredLine(long id, Period period, Instant sourceUpdatedAt) {}

    /** The values of one line to write; {@code voyageId} and {@code currency} may be {@code null}. */
    public record LineWrite(
            Period period,
            long tradeId,
            Long voyageId,
            long accountId,
            BigDecimal value,
            String currency,
            String sourceSystem,
            String sourceKey,
            Instant sourceUpdatedAt,
            long loadBatchId) {}
}
