package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.ClaimPaymentStore;
import io.claimbuoy.billing.domain.claim.PaidLines.Line;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcClaimPaymentStore implements ClaimPaymentStore {

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcClaimPaymentStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public void keep(Collection<Decision> decisions) {
    database
        .sql(
            """
            with said as materialized (
              select (one ->> 'claim')::uuid as claim, one ->> 'payerNumber' as payer_number,
                     (one ->> 'paidOn')::date as paid_on, one -> 'lines' as lines
                from jsonb_array_elements(:decisions::jsonb) one),
            held as materialized (
              select id from claim where id in (select claim from said) and state <> 'VOIDED'
               order by id for no key update),
            told as materialized (
              select said.* from said join held on held.id = said.claim),
            decided as (
              update claim
                 set adjudicated_on = coalesce(told.paid_on, claim.adjudicated_on), version = version + 1,
                     pccn = coalesce(told.payer_number, claim.pccn),
                     task = case when claim.task = any(:silences) then null else claim.task end,
                     task_reason = case when claim.task = any(:silences) then null
                                        else claim.task_reason end
                from told
               where claim.id = told.claim),
            met as (
              update deadline due set state = 'MET', met_on = told.paid_on
                from told where due.claim_id = told.claim and due.state = 'OPEN'
                 and told.paid_on is not null)
            update claim_line line
               set paid_cents = (part.value ->> 'paidCents')::bigint,
                   allowed_cents = (part.value ->> 'allowedCents')::bigint,
                   patient_cents = (part.value ->> 'patientCents')::bigint,
                   denied_cents = (part.value ->> 'deniedCents')::bigint,
                   denied_codes = case when part.value ->> 'allowedCents' is not null
                                       then array(select jsonb_array_elements_text(part.value -> 'deniedCodes')) end,
                   decided_on = case when part.value ->> 'allowedCents' is not null
                                     then told.paid_on end
              from told cross join lateral jsonb_each(told.lines) part
             where line.id = part.key::uuid and line.claim_id = told.claim
            """)
        .param("decisions", json.writeValueAsString(decisions))
        .param(
            "silences",
            new String[] {
              "NO_FILE_ANSWER", "NO_CLAIM_ANSWER", "NOT_FOUND_AT_PAYER", "REMITTANCE_MISSING"
            })
        .update();
  }

  @Override
  public void undecided(Collection<UUID> claims) {
    database
        .sql("update claim set adjudicated_on = null where id = any(:claims) and state <> 'VOIDED'")
        .param("claims", claims.toArray(UUID[]::new))
        .update();
  }

  @Override
  public Map<UUID, List<Line>> linesOf(Collection<UUID> claims) {
    Map<UUID, List<Line>> lines = new HashMap<>();
    database
        .sql(
            """
            select claim_id, allowed_cents, denied_cents
              from claim_line where claim_id = any(:claims)
            """)
        .param("claims", claims.toArray(UUID[]::new))
        .query(
            row -> {
              lines
                  .computeIfAbsent(
                      row.getObject("claim_id", UUID.class), claim -> new ArrayList<>())
                  .add(
                      Line.of(
                          row.getObject("allowed_cents", Long.class),
                          row.getObject("denied_cents", Long.class)));
            });
    return lines;
  }
}
