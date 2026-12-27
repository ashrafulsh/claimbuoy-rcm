package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.ClaimRefStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class JdbcClaimRefStore implements ClaimRefStore {

  private final JdbcTemplate database;

  JdbcClaimRefStore(JdbcTemplate database) {
    this.database = database;
  }

  @Override
  public void keep(List<KnownClaim> claims) {
    UUID tenant = TenantContext.require().tenant();
    database.batchUpdate(
        """
        insert into claim_ref
          (claim_id, tenant_id, practice_id, payer_id, encounter_id, patient_id, order_no)
        values (?, ?, ?, ?, ?, ?, ?) on conflict (claim_id) do nothing
        """,
        claims.stream()
            .map(
                claim ->
                    new Object[] {
                      claim.id(),
                      tenant,
                      claim.practice(),
                      claim.payer(),
                      claim.encounter(),
                      claim.patient(),
                      claim.order()
                    })
            .toList());
    database.batchUpdate(
        """
        insert into claim_line_ref
          (claim_line_id, tenant_id, practice_id, claim_id, charge_line_id, line_no, code,
           modifiers, charge_cents, expected_cents)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (claim_line_id) do nothing
        """,
        claims.stream()
            .flatMap(
                claim ->
                    claim.lines().stream()
                        .map(
                            line ->
                                new Object[] {
                                  line.id(),
                                  tenant,
                                  claim.practice(),
                                  claim.id(),
                                  line.chargeLine(),
                                  line.no(),
                                  line.code(),
                                  line.modifiers().toArray(String[]::new),
                                  line.chargeCents(),
                                  line.expectedCents()
                                }))
            .toList());
  }

  @Override
  public void keepNumbers(List<KnownNumber> numbers) {
    UUID tenant = TenantContext.require().tenant();
    database.batchUpdate(
        """
        insert into claim_pcn_ref (tenant_id, pcn, practice_id, claim_id, seq, frequency)
        values (?, ?, ?, ?, ?, ?) on conflict (tenant_id, pcn) do nothing
        """,
        numbers.stream()
            .map(
                sent ->
                    new Object[] {
                      tenant,
                      sent.pcn(),
                      sent.practice(),
                      sent.claim(),
                      sent.seq(),
                      sent.frequency()
                    })
            .toList());
  }
}
