alter table claim drop constraint claim_task_check;
alter table claim add constraint claim_task_check
  check (task in ('CORRECTION_FAILED', 'VOID_FAILED', 'NEW_CLAIM_FAILED', 'ARRIVED_LATE'));

create index claim_batch_waiting on claim_batch (tenant_id, created_at) where state = 'QUEUED';
