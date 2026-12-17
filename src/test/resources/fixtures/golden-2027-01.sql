-- Golden dataset for January 2027. All names and figures are fictitious.
-- Expected results are listed in docs/06-testing.md. Load after V1__baseline.sql.

insert into vessel (imo_number, name, capacity_ceu, ownership) values
    ('9000001', 'BPP ALPHA', 6500, 'OWNED'),
    ('9000002', 'BPP BRAVO', 7500, 'CHARTERED');

insert into trade (code, name, origin_region, destination_region, round_voyage_days) values
    ('KR-EU', 'Korea to Europe',        'KOREA', 'EUROPE',        60),
    ('KR-NA', 'Korea to North America', 'KOREA', 'NORTH_AMERICA', 45);

insert into fx_rate_set (code, description) values ('FY2027-BUDGET', 'Budget rates for fiscal year 2027');

insert into fx_rate (fx_rate_set_id, period, currency, rate_to_usd)
select s.id, date '2027-01-01', v.currency, v.rate
from fx_rate_set s,
     (values ('KRW', 0.00070000), ('EUR', 1.10000000)) as v (currency, rate)
where s.code = 'FY2027-BUDGET';

insert into plan_version (code, type, fiscal_year, status, fx_rate_set_id, description, created_by)
select 'FY2027-BUDGET-V1', 'BUDGET', 2027, 'DRAFT', s.id, 'Golden budget', 'fixture'
from fx_rate_set s
where s.code = 'FY2027-BUDGET';

insert into plan_line (plan_version_id, period, trade_id, account_id, value, currency, updated_by)
select pv.id, date '2027-01-01', t.id, a.id, v.value, v.currency, 'fixture'
from (values
          ('KR-EU', 'VOL_CEU',          12000, null),
          ('KR-EU', 'CAP_CEU',          15000, null),
          ('KR-EU', 'DAYS_VOYAGE',        120, null),
          ('KR-EU', 'REV_FREIGHT',    9600000, 'USD'),
          ('KR-EU', 'COST_BUNKER',    2100000, 'USD'),
          ('KR-EU', 'COST_PORT',       400000, 'EUR'),
          ('KR-EU', 'COST_CANAL',      500000, 'USD'),
          ('KR-EU', 'COST_CARGO',   700000000, 'KRW'),
          ('KR-EU', 'COST_CHARTER',   2400000, 'USD'),
          ('KR-NA', 'VOL_CEU',           8000, null),
          ('KR-NA', 'CAP_CEU',          10000, null),
          ('KR-NA', 'DAYS_VOYAGE',         90, null),
          ('KR-NA', 'REV_FREIGHT',    7200000, 'USD'),
          ('KR-NA', 'COST_BUNKER',    1500000, 'USD'),
          ('KR-NA', 'COST_PORT',       300000, 'USD'),
          ('KR-NA', 'COST_CHARTER',   1800000, 'USD')
     ) as v (trade_code, account_code, value, currency)
join trade t on t.code = v.trade_code
join account a on a.code = v.account_code
cross join plan_version pv
where pv.code = 'FY2027-BUDGET-V1';

-- Actuals. Several source lines per (trade, account) on purpose: they must be summed,
-- and non-USD lines must be converted one by one before summing.
insert into actual_line (period, trade_id, account_id, value, currency,
                         source_system, source_key, source_updated_at, load_batch_id)
select date '2027-01-01', t.id, a.id, v.value, v.currency,
       v.source_system, v.source_key, timestamptz '2027-02-02 00:00:00+00', 1
from (values
          ('KR-EU', 'VOL_CEU',           5900, null,  'CARGO',   'c-eu-vol-1'),
          ('KR-EU', 'VOL_CEU',           5500, null,  'CARGO',   'c-eu-vol-2'),
          ('KR-EU', 'CAP_CEU',          15000, null,  'OPS',     'o-eu-cap-1'),
          ('KR-EU', 'DAYS_VOYAGE',        124, null,  'OPS',     'o-eu-days-1'),
          ('KR-EU', 'REV_FREIGHT',    9348000, 'USD', 'CARGO',   'c-eu-rev-1'),
          ('KR-EU', 'COST_BUNKER',    2250000, 'USD', 'FINANCE', 'f-eu-bunker-1'),
          ('KR-EU', 'COST_PORT',       200000, 'EUR', 'FINANCE', 'f-eu-port-1'),
          ('KR-EU', 'COST_PORT',       210000, 'EUR', 'FINANCE', 'f-eu-port-2'),
          ('KR-EU', 'COST_CANAL',      500000, 'USD', 'FINANCE', 'f-eu-canal-1'),
          ('KR-EU', 'COST_CARGO',   340000123, 'KRW', 'FINANCE', 'f-eu-cargo-1'),
          ('KR-EU', 'COST_CARGO',   339999877, 'KRW', 'FINANCE', 'f-eu-cargo-2'),
          ('KR-EU', 'COST_CHARTER',   2400000, 'USD', 'FINANCE', 'f-eu-charter-1'),
          ('KR-NA', 'VOL_CEU',           8400, null,  'CARGO',   'c-na-vol-1'),
          ('KR-NA', 'CAP_CEU',          10000, null,  'OPS',     'o-na-cap-1'),
          ('KR-NA', 'DAYS_VOYAGE',         88, null,  'OPS',     'o-na-days-1'),
          ('KR-NA', 'REV_FREIGHT',    7476000, 'USD', 'CARGO',   'c-na-rev-1'),
          ('KR-NA', 'COST_BUNKER',    1560000, 'USD', 'FINANCE', 'f-na-bunker-1'),
          ('KR-NA', 'COST_PORT',       310000, 'USD', 'FINANCE', 'f-na-port-1'),
          ('KR-NA', 'COST_CANAL',      120000, 'USD', 'FINANCE', 'f-na-canal-1'),
          ('KR-NA', 'COST_CHARTER',   1800000, 'USD', 'FINANCE', 'f-na-charter-1')
     ) as v (trade_code, account_code, value, currency, source_system, source_key)
join trade t on t.code = v.trade_code
join account a on a.code = v.account_code;
