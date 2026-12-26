alter table sim_claim
  drop constraint sim_claim_answer_state_check,
  add constraint sim_claim_answer_state_check check (answer_state in ('WAITING', 'ANSWERED', 'REFUSED'));
create index sim_claim_of_member on sim_claim (partner, member_id);

alter table sim_event
  drop constraint sim_event_kind_check,
  add constraint sim_event_kind_check check (kind in ('SYNTAX_ANSWER', 'ENVELOPE_REFUSAL', 'AUTHORIZATION_ANSWER', 'FRONT_DOOR_ANSWER'));
