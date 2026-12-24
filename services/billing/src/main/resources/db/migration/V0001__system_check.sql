create table system_check (
  id uuid primary key default uuidv7(),
  status text not null check (status in ('RUNNING', 'PASSED', 'FAILED')),
  postgres_ms integer check (postgres_ms >= 0),
  kafka_ms integer check (kafka_ms >= 0),
  rabbit_ms integer check (rabbit_ms >= 0),
  redis_ms integer check (redis_ms >= 0),
  search_ms integer check (search_ms >= 0),
  started_at timestamptz not null,
  finished_at timestamptz,
  check ((status = 'RUNNING') = (finished_at is null))
);

create index system_check_running on system_check (started_at) where status = 'RUNNING';

grant select, insert, update on system_check to billing_app;
