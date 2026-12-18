-- Commission rate per salesperson (a login that makes sales), for the Sales Person Commission report.
-- kind PCT = percent of each invoice's net amount; FLAT = a fixed taka amount per invoice.
create table salesperson_commission (
    user_id    uuid primary key references app_user(id),
    kind       varchar(4)    not null default 'PCT' check (kind in ('PCT', 'FLAT')),
    rate       numeric(12,2) not null default 0 check (rate >= 0),
    updated_at timestamptz   not null default now()
);
