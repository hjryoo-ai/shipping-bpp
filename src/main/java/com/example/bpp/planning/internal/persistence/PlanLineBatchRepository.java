package com.example.bpp.planning.internal.persistence;

import com.example.bpp.planning.internal.domain.LineChange;
import com.example.bpp.shared.LineValue;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Batch SQL that writes {@code plan_line}. Joins the caller's transaction. The trigger
 * {@code trg_plan_line_guard} refuses every statement on a confirmed version's lines (INV-P1).
 */
@Repository
public class PlanLineBatchRepository {

    private final JdbcClient jdbc;

    PlanLineBatchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Upserts every {@link LineChange.Put} in one JDBC batch and deletes every {@link LineChange.Remove}
     * in another. Keys must be distinct.
     */
    public void apply(long planVersionId, List<LineChange> changes, String actor, Instant now) {
        List<LineChange.Put> puts = new ArrayList<>();
        List<LineChange.Remove> removes = new ArrayList<>();
        for (LineChange change : changes) {
            switch (change) {
                case LineChange.Put put -> puts.add(put);
                case LineChange.Remove remove -> removes.add(remove);
            }
        }
        upsert(planVersionId, puts, actor, now);
        delete(planVersionId, removes);
    }

    /** Copies every line of {@code fromVersionId} to {@code toVersionId} in one statement; returns the number of lines. */
    public int copy(long fromVersionId, long toVersionId, String actor, Instant now) {
        return jdbc.sql("""
                        insert into plan_line (plan_version_id, period, trade_id, account_id, value, currency, updated_by, updated_at)
                        select :toVersionId, period, trade_id, account_id, value, currency, :actor, :now
                        from plan_line
                        where plan_version_id = :fromVersionId
                        """)
                .param("toVersionId", toVersionId)
                .param("fromVersionId", fromVersionId)
                .param("actor", actor)
                .param("now", utc(now))
                .update();
    }

    private void upsert(long planVersionId, List<LineChange.Put> puts, String actor, Instant now) {
        if (puts.isEmpty()) {
            return;
        }
        var batch = jdbc.sql("""
                        insert into plan_line (plan_version_id, period, trade_id, account_id, value, currency, updated_by, updated_at)
                        values (:versionId, :period, :tradeId, :accountId, :value, :currency, :actor, :now)
                        on conflict (plan_version_id, period, trade_id, account_id) do update
                        set value = excluded.value,
                            currency = excluded.currency,
                            updated_by = excluded.updated_by,
                            updated_at = excluded.updated_at
                        """)
                .batch();
        OffsetDateTime at = utc(now);
        for (LineChange.Put put : puts) {
            batch = batch.entry(entry -> entry
                    .param("versionId", planVersionId)
                    .param("period", put.period().firstDay())
                    .param("tradeId", put.tradeId())
                    .param("accountId", put.accountId())
                    .param("value", put.value().number())
                    .param("currency", LineValue.currencyOf(put.value()), Types.VARCHAR)
                    .param("actor", actor)
                    .param("now", at));
        }
        batch.update();
    }

    private void delete(long planVersionId, List<LineChange.Remove> removes) {
        if (removes.isEmpty()) {
            return;
        }
        var batch = jdbc.sql("""
                        delete from plan_line
                        where plan_version_id = :versionId and period = :period and trade_id = :tradeId and account_id = :accountId
                        """)
                .batch();
        for (LineChange.Remove remove : removes) {
            batch = batch.entry(entry -> entry
                    .param("versionId", planVersionId)
                    .param("period", remove.period().firstDay())
                    .param("tradeId", remove.tradeId())
                    .param("accountId", remove.accountId()));
        }
        batch.update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
