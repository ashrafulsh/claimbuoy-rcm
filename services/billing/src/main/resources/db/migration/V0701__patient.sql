create table patient_counter (
  practice_id uuid primary key,
  tenant_id uuid not null,
  last bigint not null check (last between 1 and 99999999),
  foreign key (tenant_id, practice_id) references practice (tenant_id, id)
);

create table patient (
  id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  number text not null check (number ~ '^P[0-9]{8}$'),
  first_name_enc bytea not null,
  last_name_enc bytea not null,
  birth_date_enc bytea not null,
  birth_year smallint not null check (birth_year between 1900 and 2199),
  sex_code char(1) not null check (sex_code in ('F', 'M', 'U')),
  address_enc bytea,
  phone_enc bytea,
  email_enc bytea,
  guarantor_enc bytea,
  registered_because_enc bytea,
  name_dob_bidx bytea not null check (length(name_dob_bidx) = 32),
  estimate_cents bigint check (estimate_cents between 1 and 9999999999),
  estimate_date date,
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'INACTIVE')),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (practice_id, number),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id) references practice (tenant_id, id),
  constraint patient_estimate_whole check ((estimate_cents is null) = (estimate_date is null))
);

create index patient_same_person on patient (practice_id, name_dob_bidx);

create table coverage (
  id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  patient_id uuid not null,
  payer_id uuid not null,
  order_no smallint not null check (order_no between 1 and 3),
  relationship text not null check (relationship in ('SELF', 'SPOUSE', 'CHILD', 'OTHER')),
  member_id_enc bytea not null,
  member_id_bidx bytea not null check (length(member_id_bidx) = 32),
  subscriber_enc bytea,
  effective daterange not null check (not isempty(effective) and not lower_inf(effective)),
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'INACTIVE')),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  foreign key (tenant_id, practice_id, patient_id) references patient (tenant_id, practice_id, id),
  foreign key (tenant_id, payer_id) references payer (tenant_id, id),
  constraint coverage_subscriber check ((subscriber_enc is null) = (relationship = 'SELF')),
  constraint coverage_order_once exclude using gist (patient_id with =, order_no with =, effective with &&)
    where (status = 'ACTIVE')
);

create index coverage_same_member on coverage (practice_id, payer_id, member_id_bidx);
create index coverage_list on coverage (patient_id);

select platform.enable_tenant_rls('patient_counter', true);
select platform.enable_tenant_rls('patient', true);
select platform.enable_tenant_rls('coverage', true);

grant select, insert, update on patient_counter, patient, coverage to billing_app;
