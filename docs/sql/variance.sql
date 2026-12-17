-- Reference read model: plan vs actual by period, trade and account.
--
-- MONEY accounts are converted to USD line by line (rounded to 2 decimals) with the
-- FX rate set pinned to the plan version, and only then summed. USD lines are not converted.
-- Parameters: :planVersionId, :fromPeriod, :toPeriod (first day of month, both inclusive)
--
-- missing_fx > 0 on any row means a non-USD line had no rate; the API must answer
-- 422 fx-rate-missing instead of returning figures.
with fx as (
    select r.period, r.currency, r.rate_to_usd
    from fx_rate r
    join plan_version pv on pv.fx_rate_set_id = r.fx_rate_set_id
    where pv.id = :planVersionId
),
p as (
    select pl.period, pl.trade_id, pl.account_id,
           sum(case
                   when a.unit <> 'MONEY' then pl.value
                   when pl.currency = 'USD' then pl.value
                   else round(pl.value * fx.rate_to_usd, 2)
               end) as value,
           count(*) filter (where a.unit = 'MONEY' and pl.currency <> 'USD' and fx.rate_to_usd is null) as missing_fx
    from plan_line pl
    join account a on a.id = pl.account_id
    left join fx on fx.period = pl.period and fx.currency = pl.currency
    where pl.plan_version_id = :planVersionId
      and pl.period between :fromPeriod and :toPeriod
    group by pl.period, pl.trade_id, pl.account_id
),
act as (
    select al.period, al.trade_id, al.account_id,
           sum(case
                   when a.unit <> 'MONEY' then al.value
                   when al.currency = 'USD' then al.value
                   else round(al.value * fx.rate_to_usd, 2)
               end) as value,
           count(*) filter (where a.unit = 'MONEY' and al.currency <> 'USD' and fx.rate_to_usd is null) as missing_fx
    from actual_line al
    join account a on a.id = al.account_id
    left join fx on fx.period = al.period and fx.currency = al.currency
    where al.period between :fromPeriod and :toPeriod
    group by al.period, al.trade_id, al.account_id
)
select period,
       t.code                                         as trade_code,
       a.code                                         as account_code,
       a.type                                         as account_type,
       a.cost_class                                   as cost_class,
       coalesce(p.value, 0)                           as plan_value,
       coalesce(act.value, 0)                         as actual_value,
       coalesce(act.value, 0) - coalesce(p.value, 0)  as variance,
       case
           when coalesce(p.value, 0) = 0 then null
           else round((coalesce(act.value, 0) - p.value) / abs(p.value) * 100, 2)
       end                                            as variance_pct,
       coalesce(p.missing_fx, 0) + coalesce(act.missing_fx, 0) as missing_fx
from p
full outer join act using (period, trade_id, account_id)
join trade t on t.id = trade_id
join account a on a.id = account_id
order by period, t.code, a.sort_order;
