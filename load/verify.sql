select 'released remittance differs from its claims' as fault,
       remittance.id,
       remittance.total_cents as declared,
       coalesce(sum(remit_claim.paid_cents), 0) - remittance.provider_adj_cents as told,
       remittance.claim_count as claims_declared,
       count(remit_claim.id) as claims_told
  from remittance
  left join remit_claim
    on remit_claim.remittance_id = remittance.id
   and remit_claim.position <= remittance.release_position
 where remittance.state = 'RELEASED'
 group by remittance.id
having remittance.total_cents
         <> coalesce(sum(remit_claim.paid_cents), 0) - remittance.provider_adj_cents
    or remittance.claim_count <> count(remit_claim.id);
