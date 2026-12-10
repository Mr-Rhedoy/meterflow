-- =====================================================================
-- MeterFlow schema. One schema, tables grouped by owning module.
-- Money columns are numeric(19,2): BDT paisa / USD cents are exact.
-- =====================================================================

-- ---------- metering ----------
create table billable_metric (
    code         varchar(64) primary key,
    name         text        not null,
    aggregation  varchar(20) not null,           -- SUM, COUNT, MAX, UNIQUE_COUNT, LATEST
    field_name   varchar(64),                    -- property to aggregate (null = event quantity)
    filters      jsonb       not null default '{}'::jsonb,
    created_at   timestamptz not null
);

create table usage_event (
    id               bigserial primary key,
    customer_id      varchar(100)  not null,
    metric_code      varchar(64)   not null,
    quantity         numeric(30,6) not null,
    occurred_at      timestamptz   not null,
    idempotency_key  varchar(128)  not null,
    properties       jsonb         not null default '{}'::jsonb,
    received_at      timestamptz   not null,
    processed        boolean       not null default false,  -- consumed by the async queue worker
    invoice_id       uuid,                                  -- invoice that claimed this event (exactly once)
    billing_status   varchar(12),                           -- BILLED, ADJUSTMENT, EXPIRED, UNBILLABLE
    constraint uq_usage_event_idempotency unique (customer_id, idempotency_key)
);
create index ix_usage_unbilled   on usage_event (customer_id, occurred_at) where invoice_id is null;
create index ix_usage_invoice    on usage_event (invoice_id, metric_code, occurred_at);
create index ix_usage_customer   on usage_event (customer_id, metric_code, occurred_at);
create index ix_usage_queue      on usage_event (id) where not processed;

-- ---------- catalogue ----------
create table plan (
    code        varchar(64) primary key,
    name        text        not null,
    created_at  timestamptz not null
);

create table plan_version (
    id          uuid primary key,
    plan_code   varchar(64) not null references plan (code),
    version     int         not null,
    currency    varchar(3)  not null,
    trial_days  int         not null default 0,
    definition  jsonb       not null,
    created_at  timestamptz not null,
    constraint uq_plan_version unique (plan_code, version)
);

create table tax_rule (
    code   varchar(32) primary key,
    name   text          not null,
    rate   numeric(7,4)  not null
);

-- ---------- subscriptions ----------
create table customer (
    id             varchar(100) primary key,
    name           text        not null,
    email          text,
    tax_rule_code  varchar(32) references tax_rule (code),
    created_at     timestamptz not null
);

create table subscription (
    id                       uuid primary key,
    customer_id              varchar(100) not null references customer (id),
    plan_version_id          uuid         not null references plan_version (id),
    currency                 varchar(3)   not null,
    status                   varchar(16)  not null,
    started_at               timestamptz  not null,
    trial_end                timestamptz,
    auto_convert             boolean      not null default true,
    anchor_day               int          not null,
    current_period_start     timestamptz  not null,
    current_period_end       timestamptz  not null,
    billing_active           boolean      not null,
    pending_plan_version_id  uuid references plan_version (id),
    cancel_at_period_end     boolean      not null default false,
    ended_at                 timestamptz,
    version                  bigint       not null default 0,
    created_at               timestamptz  not null
);
create unique index uq_live_subscription on subscription (customer_id)
    where status in ('TRIALING', 'ACTIVE', 'PAUSED');
create index ix_subscription_due on subscription (current_period_end) where billing_active;

create table subscription_phase (
    id               uuid primary key,
    subscription_id  uuid        not null references subscription (id),
    plan_version_id  uuid        not null references plan_version (id),
    starts_at        timestamptz not null,
    ends_at          timestamptz
);
create index ix_phase_subscription on subscription_phase (subscription_id, starts_at);

create table subscription_pause (
    id               uuid primary key,
    subscription_id  uuid        not null references subscription (id),
    starts_at        timestamptz not null,
    ends_at          timestamptz
);

-- ---------- invoicing ----------
create sequence invoice_number_seq;
create sequence credit_note_number_seq;

create table invoice (
    id                  uuid primary key,
    number              varchar(32) unique,
    customer_id         varchar(100) not null,
    subscription_id     uuid         not null,
    plan_version_id     uuid         not null,
    period_start        timestamptz  not null,
    period_end          timestamptz  not null,
    currency            varchar(3)   not null,
    status              varchar(12)  not null,
    tax_rule_code       varchar(32),
    tax_rule_name       text,
    tax_rate            numeric(7,4) not null default 0,
    subtotal            numeric(19,2) not null,
    tax_total           numeric(19,2) not null,
    total               numeric(19,2) not null,
    credits_applied     numeric(19,2) not null default 0,
    credit_notes_total  numeric(19,2) not null default 0,
    amount_due          numeric(19,2) not null,
    created_at          timestamptz  not null,
    finalised_at        timestamptz,
    paid_at             timestamptz,
    version             bigint       not null default 0,
    -- the exactly-once guarantee of the billing run: one invoice per subscription period
    constraint uq_invoice_period unique (subscription_id, period_start)
);
create index ix_invoice_customer on invoice (customer_id, period_start);
create index ix_invoice_status on invoice (status);

create table invoice_line (
    id             uuid primary key,
    invoice_id     uuid          not null references invoice (id),
    position       int           not null,
    kind           varchar(20)   not null,  -- FIXED, USAGE, ADJUSTMENT, MINIMUM, INFO
    description    text          not null,
    charge_type    varchar(32),
    metric_code    varchar(64),
    quantity       numeric(30,6),
    event_count    bigint,
    amount         numeric(19,2) not null,
    tax_amount     numeric(19,2) not null default 0,
    usage_from     timestamptz,
    usage_to       timestamptz,
    price_rule     jsonb,
    calculation    jsonb
);
create index ix_invoice_line_invoice on invoice_line (invoice_id, position);

create table credit_wallet (
    customer_id  varchar(100)  not null,
    currency     varchar(3)    not null,
    balance      numeric(19,2) not null,
    version      bigint        not null default 0,
    primary key (customer_id, currency)
);

create table credit_ledger (
    id           uuid primary key,
    customer_id  varchar(100)  not null,
    currency     varchar(3)    not null,
    amount       numeric(19,2) not null,
    reason       text          not null,
    invoice_id   uuid,
    created_at   timestamptz   not null
);

create table credit_note (
    id          uuid primary key,
    number      varchar(32)   not null unique,
    invoice_id  uuid          not null references invoice (id),
    amount      numeric(19,2) not null,
    reason      text          not null,
    refunded_to_wallet boolean not null,
    created_at  timestamptz   not null
);

create table budget (
    customer_id  varchar(100) primary key,
    amount       numeric(19,2) not null,
    currency     varchar(3)    not null
);

create table budget_alert (
    customer_id   varchar(100)  not null,
    period_start  timestamptz   not null,
    threshold     int           not null,
    estimate      numeric(19,2) not null,
    fired_at      timestamptz   not null,
    primary key (customer_id, period_start, threshold)
);

-- ---------- payments ----------
create table payment_method (
    customer_id  varchar(100) primary key,
    token        varchar(100) not null,
    updated_at   timestamptz  not null
);

create table payment_attempt (
    id              uuid primary key,
    invoice_id      uuid          not null,
    customer_id     varchar(100)  not null,
    amount          numeric(19,2) not null,
    currency        varchar(3)    not null,
    attempt_no      int           not null,
    succeeded       boolean       not null,
    failure_reason  text,
    attempted_at    timestamptz   not null
);
create index ix_payment_attempt_invoice on payment_attempt (invoice_id);

create table dunning_case (
    id              uuid primary key,
    invoice_id      uuid         not null unique,
    customer_id     varchar(100) not null,
    state           varchar(16)  not null,  -- RETRYING, PAST_DUE, SUSPENDED, RESOLVED
    first_failed_at timestamptz  not null,
    retries_done    int          not null default 0,
    next_action_at  timestamptz,
    resolved_at     timestamptz,
    version         bigint       not null default 0
);
create index ix_dunning_due on dunning_case (next_action_at) where state <> 'RESOLVED';

create table account_standing (
    customer_id  varchar(100) primary key,
    status       varchar(16)  not null,     -- ACTIVE, DUNNING, PAST_DUE, SUSPENDED
    updated_at   timestamptz  not null,
    version      bigint       not null default 0
);

-- ---------- notifications ----------
create table notification (
    id           uuid primary key,
    customer_id  varchar(100) not null,
    type         varchar(40)  not null,
    subject      text         not null,
    body         text         not null,
    created_at   timestamptz  not null
);
create index ix_notification_customer on notification (customer_id, created_at);

create table webhook_endpoint (
    id           uuid primary key,
    url          text        not null,
    secret       text        not null,
    event_types  text        not null,   -- comma separated, '*' = all
    active       boolean     not null default true,
    created_at   timestamptz not null
);

create table webhook_delivery (
    id                uuid primary key,
    endpoint_id       uuid         not null references webhook_endpoint (id),
    event_type        varchar(60)  not null,
    event_id          varchar(100) not null,
    payload           text         not null,
    status            varchar(12)  not null,   -- PENDING, DELIVERED, FAILED
    attempts          int          not null default 0,
    next_attempt_at   timestamptz,
    last_status_code  int,
    created_at        timestamptz  not null,
    delivered_at      timestamptz,
    constraint uq_webhook_event unique (endpoint_id, event_id)
);
create index ix_webhook_due on webhook_delivery (next_attempt_at) where status = 'PENDING';

create table webhook_attempt (
    id            uuid primary key,
    delivery_id   uuid        not null references webhook_delivery (id),
    attempt_no    int         not null,
    status_code   int,
    error         text,
    duration_ms   bigint      not null,
    manual        boolean     not null default false,
    attempted_at  timestamptz not null
);
