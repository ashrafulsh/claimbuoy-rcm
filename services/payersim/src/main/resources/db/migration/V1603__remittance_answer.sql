alter table sim_event
  drop constraint sim_event_kind_check,
  add constraint sim_event_kind_check check (kind in ('SYNTAX_ANSWER', 'ENVELOPE_REFUSAL', 'AUTHORIZATION_ANSWER', 'FRONT_DOOR_ANSWER', 'REMITTANCE'));
