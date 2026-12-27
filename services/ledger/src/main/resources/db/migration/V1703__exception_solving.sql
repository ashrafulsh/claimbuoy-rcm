create index posting_exception_age on posting_exception (practice_id, created_at, id) where state = 'OPEN';
create index posting_exception_new on posting_exception (tenant_id, created_at) where state = 'OPEN' and reason = 'CLAIM_NOT_FOUND';
