alter table claim_line
  add column paid_cents bigint,
  add column allowed_cents bigint,
  add column patient_cents bigint,
  add column denied_cents bigint,
  add column denied_codes text[],
  add column decided_on date,
  add constraint claim_line_decided check (
    num_nonnulls(paid_cents, allowed_cents, patient_cents, denied_cents, denied_codes, decided_on) in (0, 6));

grant update (paid_cents, allowed_cents, patient_cents, denied_cents, denied_codes, decided_on) on claim_line to billing_app;
