create table tenant_registry (
  id uuid primary key default uuidv7(),
  name text not null unique check (length(name) between 1 and 120),
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'SUSPENDED')),
  created_at timestamptz not null default now(),
  created_by uuid
);

create table practice (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null references tenant_registry,
  code text not null check (code ~ '^[A-Z0-9]{2,12}$'),
  name text not null check (length(name) between 1 and 120),
  npi text not null check (npi ~ '^[0-9]{10}$'),
  tax_id_enc bytea,
  time_zone text not null,
  currency char(3) not null default 'USD' check (currency = 'USD'),
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'CLOSED')),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, code),
  unique (tenant_id, id)
);

create table app_user (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null references tenant_registry,
  subject uuid not null unique,
  username text not null unique check (username ~ '^[a-z][a-z0-9._-]{2,39}$'),
  display_name text not null check (length(display_name) between 1 and 80),
  email text not null check (length(email) between 3 and 254),
  all_practices boolean not null default false,
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'DEACTIVATED')),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, id)
);

create index app_user_list on app_user (tenant_id, username);

create table user_role (
  user_id uuid not null,
  tenant_id uuid not null,
  role text not null,
  primary key (user_id, role),
  foreign key (tenant_id, user_id) references app_user (tenant_id, id)
);

create index user_role_by_role on user_role (tenant_id, role);

create table user_practice (
  user_id uuid not null,
  practice_id uuid not null,
  tenant_id uuid not null,
  primary key (user_id, practice_id),
  foreign key (tenant_id, user_id) references app_user (tenant_id, id),
  foreign key (tenant_id, practice_id) references practice (tenant_id, id)
);

create index user_practice_by_practice on user_practice (tenant_id, practice_id);

select platform.enable_tenant_rls('practice', true, 'id');
select platform.enable_tenant_rls('app_user', false);
select platform.enable_tenant_rls('user_role', false);
select platform.enable_tenant_rls('user_practice', true);

grant select, insert, update on tenant_registry, practice, app_user to billing_app;
grant select, insert, delete on user_role, user_practice to billing_app;
