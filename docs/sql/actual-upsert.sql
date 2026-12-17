-- Reference statement: idempotent upsert of one actual line.
--
-- Returns one row when the line was written:
--   inserted = true   -> new line (outcome APPLIED)
--   inserted = false  -> existing line replaced by a newer source version (outcome APPLIED)
-- Returns no row when the stored line is as new or newer (outcome SKIPPED).
-- The period-closed check happens before this statement runs (outcome REJECTED, PERIOD_CLOSED).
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
