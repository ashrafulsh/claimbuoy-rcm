create table inquiry (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  partner_id uuid not null,
  kind text not null check (kind in ('ELIGIBILITY', 'STATUS', 'AUTHORIZATION')),
  trace_no text not null check (trace_no ~ '^[A-Z0-9]{20}$'),
  correlation_id uuid not null,
  state text not null default 'OPEN' check (state in ('OPEN', 'ANSWERED', 'FAILED')),
  request_file_id uuid,
  response_file_id uuid,
  asked_until timestamptz,
  attempts integer not null default 0,
  last_error text check (length(last_error) <= 200),
  created_at timestamptz not null default now(),
  answered_at timestamptz,
  unique (tenant_id, trace_no),
  unique (tenant_id, kind, correlation_id),
  check ((state = 'ANSWERED') = (response_file_id is not null)),
  foreign key (tenant_id, partner_id) references partner (tenant_id, id),
  foreign key (tenant_id, request_file_id) references raw_file (tenant_id, id),
  foreign key (tenant_id, response_file_id) references raw_file (tenant_id, id)
);
create index inquiry_request on inquiry (request_file_id);
create index inquiry_response on inquiry (response_file_id) where response_file_id is not null;

select platform.enable_tenant_rls('inquiry', true);

grant select, insert, update on inquiry to edi_app;
