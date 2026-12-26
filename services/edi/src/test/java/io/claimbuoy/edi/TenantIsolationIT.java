package io.claimbuoy.edi;

import io.claimbuoy.testkit.TenantIsolation;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@ContextConfiguration(initializers = EdiServices.class)
class TenantIsolationIT extends TenantIsolation {

  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private UUID owner;

  @BeforeEach
  void fillEveryTable() {
    owner = UUID.randomUUID();
    Desk.inside(
        owner,
        () ->
            new TransactionTemplate(transactions)
                .execute(
                    status ->
                        database
                            .sql(
                                """
                                with company as (
                                  insert into partner
                                    (tenant_id, name, sender_id, receiver_id, base_url, secret_enc,
                                     poll_seconds)
                                  values (:tenant, 'Demo', 'CLAIMBUOY', 'PAYERSIM', 'http://nowhere',
                                          '\\x00', 60)
                                  returning id),
                                counter as (
                                  insert into control_counter (tenant_id, partner_id, kind, last)
                                  select :tenant, id, 'ISA', 1 from company),
                                file as (
                                  insert into raw_file
                                    (tenant_id, partner_id, direction, partner_file_name, sha256,
                                     size_bytes, state)
                                  select :tenant, id, 'IN', 'a.txt', sha256(''), 0, 'PROCESSED'
                                    from company
                                  returning id, partner_id),
                                part as (
                                  insert into raw_chunk (raw_file_id, no, tenant_id, data)
                                  select id, 0, :tenant, '\\x00' from file),
                                arrival as (
                                  insert into raw_arrival (raw_file_id, tenant_id)
                                  select id, :tenant from file),
                                envelope as (
                                  insert into interchange
                                    (tenant_id, partner_id, raw_file_id, direction, sender_id,
                                     receiver_id, control_no, interchange_date, accepted)
                                  select :tenant, partner_id, id, 'IN', 'PAYERSIM', 'CLAIMBUOY', 1, '2026-12-25',
                                         true from file
                                  returning id),
                                question as (
                                  insert into inquiry
                                    (tenant_id, practice_id, partner_id, kind, trace_no,
                                     correlation_id)
                                  select :tenant, id, id, 'ELIGIBILITY', 'CB000000000000000001', id
                                    from company),
                                batch as (
                                  insert into outbound_batch
                                    (id, tenant_id, practice_id, payer_id, state_at)
                                  select id, :tenant, id, id, now() from company
                                  returning id),
                                leaving as (
                                  insert into outbound_claim
                                    (submission_id, tenant_id, practice_id, outbound_batch_id,
                                     claim_id, pcn, seq, frequency, position)
                                  select id, :tenant, id, id, id, 'ZZ1', 1, '1', 1 from company),
                                sets as (
                                  insert into transaction_set
                                    (tenant_id, interchange_id, group_control, set_control, type,
                                     state)
                                  select :tenant, id, 1, '0001', '999', 'ACCEPTED' from envelope)
                                insert into ack_result
                                  (tenant_id, raw_file_id, kind, about_control_no, code)
                                select :tenant, id, 'TA1', 1, 'A' from file
                                """)
                            .param("tenant", owner)
                            .update()));
  }

  @Override
  protected UUID tenantWithARowInEveryTable() {
    return withMessages(owner);
  }
}
