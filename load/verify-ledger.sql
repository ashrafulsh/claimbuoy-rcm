select 'account 1020 is not the payment' as fault, payment.remittance_id::text as id,
       payment.total_cents - coalesce(sum(line.amount_cents), 0) as cents
  from remit_posting payment
  left join journal_line line
    on line.remittance_id = payment.remittance_id and line.account_code = 1020
   and line.tenant_id = payment.tenant_id
 where payment.state in ('POSTED', 'POSTED_WITH_EXCEPTIONS', 'POSTED_WITH_DIFFERENCE')
   and payment.deposit_id is null
 group by payment.remittance_id
having payment.total_cents <> coalesce(sum(line.amount_cents), 0)
union all
select 'a payment is not finished', remittance_id::text, total_cents
  from remit_posting where state in ('STAGING', 'POSTING')
union all
select 'a claim is booked twice', claim_id::text, count(*)
  from remit_claim_posting where state = 'POSTED' group by claim_id, remittance_id having count(*) > 1
union all
select 'the journal does not add up', 'all', sum(amount_cents)
  from journal_line having sum(amount_cents) <> 0;
