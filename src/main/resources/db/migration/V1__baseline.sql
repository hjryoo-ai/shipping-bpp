-- V1__baseline.sql
-- shipping-bpp baseline schema. Requires PostgreSQL 15 or later (UNIQUE NULLS NOT DISTINCT).
--
-- Conventions
--   * timestamps are timestamptz, written in UTC
--   * a "period" is a month, stored as the first day of that month
--   * measures live in numeric(19,4) "value" columns; "currency" is set only for MONEY accounts
--   * every table belongs to exactly one module (see docs/03-database.md)

-- =====================================================================
-- platform
-- =====================================================================

create table job (
    id            uuid         primary key,
    type          varchar(40)  not null,
    status        varchar(12)  not null check (status in ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    params        jsonb        not null default '{}'::jsonb,
    result        jsonb,
    error_message text,
    requested_by  varchar(100) not null,
    created_at    timestamptz  not null default now(),
    started_at    timestamptz,
    finished_at   timestamptz
);
create index ix_job_status_created on job (status, created_at);

create table audit_log (
    id          bigint generated always as identity primary key,
    occurred_at timestamptz  not null default now(),
    actor       varchar(100) not null,
    action      varchar(60)  not null,
    entity_type varchar(40)  not null,
    entity_id   varchar(60)  not null,
    detail      jsonb        not null default '{}'::jsonb
);
create index ix_audit_log_entity on audit_log (entity_type, entity_id);

-- =====================================================================
-- masterdata
-- =====================================================================

create table vessel (
    id           bigint generated always as identity primary key,
    imo_number   varchar(7)   not null check (imo_number ~ '^[0-9]{7}$'),
    name         varchar(100) not null,
    capacity_ceu integer      not null check (capacity_ceu > 0),
    ownership    varchar(10)  not null check (ownership in ('OWNED', 'CHARTERED')),
    active       boolean      not null default true,
    created_at   timestamptz  not null default now(),
    updated_at   timestamptz  not null default now(),
    row_version  bigint       not null default 0,
    constraint uq_vessel_imo unique (imo_number)
);

create table trade (
    id                 bigint generated always as identity primary key,
    code               varchar(20)  not null check (code ~ '^[A-Z0-9-]{2,20}$'),
    name               varchar(100) not null,
    origin_region      varchar(40)  not null,
    destination_region varchar(40)  not null,
    round_voyage_days  integer      check (round_voyage_days > 0),
    active             boolean      not null default true,
    created_at         timestamptz  not null default now(),
    updated_at         timestamptz  not null default now(),
    row_version        bigint       not null default 0,
    constraint uq_trade_code unique (code)
);

create table port (
    id       bigint generated always as identity primary key,
    unlocode varchar(5)   not null check (unlocode ~ '^[A-Z]{2}[A-Z0-9]{3}$'),
    name     varchar(100) not null,
    constraint uq_port_unlocode unique (unlocode)
);

create table account (
    id         bigint generated always as identity primary key,
    code       varchar(30)  not null,
    name       varchar(100) not null,
    type       varchar(10)  not null check (type in ('VOLUME', 'CAPACITY', 'DAYS', 'REVENUE', 'COST')),
    unit       varchar(10)  not null check (unit in ('CEU', 'DAY', 'MONEY')),
    cost_class varchar(10)  check (cost_class in ('VOYAGE', 'VESSEL')),
    sort_order integer      not null,
    constraint uq_account_code unique (code),
    constraint ck_account_cost_class check ((type = 'COST') = (cost_class is not null)),
    constraint ck_account_unit check ((type in ('REVENUE', 'COST')) = (unit = 'MONEY'))
);

insert into account (code, name, type, unit, cost_class, sort_order) values
    ('VOL_CEU',      'Lifted volume',        'VOLUME',   'CEU',   null,     10),
    ('CAP_CEU',      'Deployed capacity',    'CAPACITY', 'CEU',   null,     20),
    ('DAYS_VOYAGE',  'Voyage days',          'DAYS',     'DAY',   null,     30),
    ('REV_FREIGHT',  'Freight revenue',      'REVENUE',  'MONEY', null,     40),
    ('REV_OTHER',    'Other revenue',        'REVENUE',  'MONEY', null,     50),
    ('COST_BUNKER',  'Bunker cost',          'COST',     'MONEY', 'VOYAGE', 60),
    ('COST_PORT',    'Port cost',            'COST',     'MONEY', 'VOYAGE', 70),
    ('COST_CANAL',   'Canal dues',           'COST',     'MONEY', 'VOYAGE', 80),
    ('COST_CARGO',   'Cargo handling cost',  'COST',     'MONEY', 'VOYAGE', 90),
    ('COST_CHARTER', 'Charter hire',         'COST',     'MONEY', 'VESSEL', 100);

create table fx_rate_set (
    id          bigint generated always as identity primary key,
    code        varchar(40)  not null,
    description varchar(200),
    locked      boolean      not null default false,
    created_at  timestamptz  not null default now(),
    constraint uq_fx_rate_set_code unique (code)
);

create table fx_rate (
    fx_rate_set_id bigint        not null references fx_rate_set (id),
    period         date          not null check (extract(day from period) = 1),
    currency       varchar(3)    not null check (currency ~ '^[A-Z]{3}$'),
    rate_to_usd    numeric(19,8) not null check (rate_to_usd > 0),
    primary key (fx_rate_set_id, period, currency)
);

create table fuel_price (
    period            date          not null check (extract(day from period) = 1),
    fuel_grade        varchar(10)   not null check (fuel_grade in ('HFO', 'VLSFO', 'MGO', 'LNG')),
    price_usd_per_ton numeric(19,2) not null check (price_usd_per_ton > 0),
    primary key (period, fuel_grade)
);

-- =====================================================================
-- planning
-- =====================================================================

create table plan_version (
    id              bigint generated always as identity primary key,
    code            varchar(40)  not null check (code ~ '^[A-Z0-9-]{3,40}$'),
    type            varchar(10)  not null check (type in ('BUDGET', 'FORECAST')),
    fiscal_year     integer      not null check (fiscal_year between 2000 and 2100),
    status          varchar(10)  not null check (status in ('DRAFT', 'CONFIRMED')),
    base_version_id bigint       references plan_version (id),
    fx_rate_set_id  bigint       not null references fx_rate_set (id),
    description     varchar(200),
    created_by      varchar(100) not null,
    created_at      timestamptz  not null default now(),
    confirmed_by    varchar(100),
    confirmed_at    timestamptz,
    row_version     bigint       not null default 0,
    constraint uq_plan_version_code unique (code),
    constraint ck_plan_version_confirmed
        check ((status = 'CONFIRMED') = (confirmed_at is not null and confirmed_by is not null))
);

create table plan_line (
    id              bigint generated always as identity primary key,
    plan_version_id bigint        not null references plan_version (id) on delete cascade,
    period          date          not null check (extract(day from period) = 1),
    trade_id        bigint        not null references trade (id),
    account_id      bigint        not null references account (id),
    value           numeric(19,4) not null,
    currency        varchar(3)    check (currency ~ '^[A-Z]{3}$'),
    updated_by      varchar(100)  not null,
    updated_at      timestamptz   not null default now(),
    constraint uq_plan_line unique (plan_version_id, period, trade_id, account_id)
);

-- Defense in depth for INV-P1: a confirmed plan version and its lines never change.
-- The application enforces this first; these triggers stop any path that bypasses it.
create function plan_version_guard() returns trigger
language plpgsql as $$
begin
    if old.status = 'CONFIRMED' then
        raise exception 'plan version % is confirmed and cannot be changed', old.id
            using errcode = 'check_violation';
    end if;
    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end
$$;

create trigger trg_plan_version_guard
    before update or delete on plan_version
    for each row execute function plan_version_guard();

create function plan_line_guard() returns trigger
language plpgsql as $$
declare
    v_version_id bigint;
    v_status     varchar(10);
begin
    if tg_op = 'DELETE' then
        v_version_id := old.plan_version_id;
    else
        v_version_id := new.plan_version_id;
    end if;

    select status into v_status from plan_version where id = v_version_id;

    if v_status = 'CONFIRMED' then
        raise exception 'plan version % is confirmed; its lines cannot be changed', v_version_id
            using errcode = 'check_violation';
    end if;

    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end
$$;

create trigger trg_plan_line_guard
    before insert or update or delete on plan_line
    for each row execute function plan_line_guard();

-- =====================================================================
-- voyage
-- =====================================================================

create table voyage (
    id                bigint generated always as identity primary key,
    voyage_no         varchar(30)  not null,
    vessel_id         bigint       not null references vessel (id),
    trade_id          bigint       not null references trade (id),
    load_port_id      bigint       references port (id),
    discharge_port_id bigint       references port (id),
    departure_date    date         not null,
    arrival_date      date         not null,
    status            varchar(10)  not null check (status in ('PLANNED', 'SAILING', 'COMPLETED', 'CANCELLED')),
    source_system     varchar(30)  not null,
    source_key        varchar(100) not null,
    source_updated_at timestamptz  not null,
    created_at        timestamptz  not null default now(),
    updated_at        timestamptz  not null default now(),
    constraint uq_voyage_no unique (voyage_no),
    constraint uq_voyage_source unique (source_system, source_key),
    constraint ck_voyage_dates check (arrival_date >= departure_date)
);
create index ix_voyage_trade_departure on voyage (trade_id, departure_date);

create table voyage_estimate_line (
    voyage_id  bigint        not null references voyage (id) on delete cascade,
    account_id bigint        not null references account (id),
    value      numeric(19,4) not null,
    currency   varchar(3)    check (currency ~ '^[A-Z]{3}$'),
    updated_by varchar(100)  not null,
    updated_at timestamptz   not null default now(),
    primary key (voyage_id, account_id)
);

-- =====================================================================
-- deployment
-- =====================================================================

create table deployment_assignment (
    id              bigint generated always as identity primary key,
    plan_version_id bigint        not null references plan_version (id) on delete cascade,
    period          date          not null check (extract(day from period) = 1),
    vessel_id       bigint        not null references vessel (id),
    trade_id        bigint        not null references trade (id),
    voyages         numeric(6,2)  not null check (voyages > 0),
    capacity_ceu    numeric(19,4) not null check (capacity_ceu >= 0),
    source          varchar(10)   not null check (source in ('MANUAL', 'OPTIMIZER')),
    updated_by      varchar(100)  not null,
    updated_at      timestamptz   not null default now(),
    constraint uq_deployment_assignment unique (plan_version_id, period, vessel_id, trade_id)
);

-- =====================================================================
-- performance
-- =====================================================================

-- A period with no row here is OPEN.
create table period_close (
    period          date         primary key check (extract(day from period) = 1),
    status          varchar(10)  not null check (status in ('CLOSING', 'CLOSED')),
    plan_version_id bigint       not null references plan_version (id),
    job_id          uuid         references job (id),
    closed_by       varchar(100),
    closed_at       timestamptz,
    constraint ck_period_close_closed check ((status = 'CLOSED') = (closed_at is not null and closed_by is not null))
);

create table actual_line (
    id                bigint generated always as identity primary key,
    period            date          not null check (extract(day from period) = 1),
    trade_id          bigint        not null references trade (id),
    voyage_id         bigint        references voyage (id),
    account_id        bigint        not null references account (id),
    value             numeric(19,4) not null,
    currency          varchar(3)    check (currency ~ '^[A-Z]{3}$'),
    source_system     varchar(30)   not null,
    source_key        varchar(100)  not null,
    source_updated_at timestamptz   not null,
    load_batch_id     bigint        not null,
    created_at        timestamptz   not null default now(),
    updated_at        timestamptz   not null default now(),
    constraint uq_actual_line_source unique (source_system, source_key)
);
create index ix_actual_line_period on actual_line (period, trade_id, account_id);
create index ix_actual_line_voyage on actual_line (voyage_id) where voyage_id is not null;

-- Frozen at month-end close. MONEY accounts are stored in USD.
create table close_variance (
    period          date          not null references period_close (period),
    plan_version_id bigint        not null references plan_version (id),
    trade_id        bigint        not null references trade (id),
    account_id      bigint        not null references account (id),
    plan_value      numeric(19,4) not null,
    actual_value    numeric(19,4) not null,
    primary key (period, plan_version_id, trade_id, account_id)
);

-- trade_id null = all trades combined. A null value means the KPI is undefined (division by zero).
create table close_kpi (
    period          date          not null references period_close (period),
    plan_version_id bigint        not null references plan_version (id),
    trade_id        bigint        references trade (id),
    kpi_code        varchar(30)   not null,
    plan_value      numeric(19,4),
    actual_value    numeric(19,4),
    constraint uq_close_kpi unique nulls not distinct (period, plan_version_id, trade_id, kpi_code)
);

-- =====================================================================
-- integration
-- =====================================================================

create table load_batch (
    id             bigint generated always as identity primary key,
    source_system  varchar(30)   not null,
    feed           varchar(12)   not null check (feed in ('VOYAGES', 'ACTUALS', 'FX_RATES')),
    status         varchar(14)   not null check (status in ('RECEIVING', 'STAGED', 'APPLIED', 'RECON_FAILED', 'FAILED')),
    received_count integer       not null default 0,
    applied_count  integer       not null default 0,
    skipped_count  integer       not null default 0,
    rejected_count integer       not null default 0,
    control_count  integer,
    control_total  numeric(19,4),
    staged_total   numeric(19,4),
    job_id         uuid          references job (id),
    started_at     timestamptz   not null default now(),
    finished_at    timestamptz
);
create index ix_load_batch_source on load_batch (source_system, feed, started_at desc);

create table stg_record (
    id                bigint generated always as identity primary key,
    load_batch_id     bigint       not null references load_batch (id) on delete cascade,
    source_key        varchar(100) not null,
    source_updated_at timestamptz  not null,
    payload           jsonb        not null,
    status            varchar(10)  not null check (status in ('RECEIVED', 'APPLIED', 'SKIPPED', 'REJECTED')),
    reject_reason     varchar(40),
    reject_detail     text,
    constraint uq_stg_record unique (load_batch_id, source_key),
    constraint ck_stg_record_reject check ((status = 'REJECTED') = (reject_reason is not null))
);
create index ix_stg_record_status on stg_record (load_batch_id, status);

-- Last cursor returned by a source for a feed. Written only after a batch reaches APPLIED (INV-L6).
create table feed_cursor (
    source_system varchar(30)  not null,
    feed          varchar(12)  not null check (feed in ('VOYAGES', 'ACTUALS', 'FX_RATES')),
    cursor_value  varchar(200) not null,
    updated_at    timestamptz  not null default now(),
    primary key (source_system, feed)
);
