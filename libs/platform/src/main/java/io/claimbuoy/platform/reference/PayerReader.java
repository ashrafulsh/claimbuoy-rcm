package io.claimbuoy.platform.reference;

import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

class PayerReader implements EventReader {

  private record Rule(
      UUID ruleId,
      LocalDate firstDay,
      LocalDate lastDay,
      Integer overpaymentDays,
      boolean omitsPatientShareInReversal) {}

  private record PayerState(
      UUID payerId, String electronicId, String name, String kind, List<Rule> rules, int version) {}

  private final JdbcTemplate database;

  PayerReader(JdbcTemplate database) {
    this.database = database;
  }

  @Override
  public String name() {
    return "payers";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.billing.reference.v1");
  }

  @Override
  public void apply(List<Event> events) {
    List<PayerState> newest =
        EventReader.newest(
            events,
            "PayerChanged",
            event -> event.payload(PayerState.class),
            PayerState::payerId,
            PayerState::version);
    if (newest.isEmpty()) {
      return;
    }
    UUID tenant = TenantContext.require().tenant();
    Set<UUID> kept =
        new HashSet<>(
            database.queryForList(
                """
                insert into payer_ref (payer_id, tenant_id, electronic_id, name, kind, version)
                select id, ?, electronic_id, name, kind, version
                  from unnest(?, ?, ?, ?, ?) as given (id, electronic_id, name, kind, version)
                on conflict (payer_id) do update
                  set electronic_id = excluded.electronic_id, name = excluded.name,
                      kind = excluded.kind, version = excluded.version
                where payer_ref.version < excluded.version
                returning payer_id
                """,
                UUID.class,
                tenant,
                newest.stream().map(PayerState::payerId).toArray(UUID[]::new),
                newest.stream().map(PayerState::electronicId).toArray(String[]::new),
                newest.stream().map(PayerState::name).toArray(String[]::new),
                newest.stream().map(PayerState::kind).toArray(String[]::new),
                newest.stream().map(PayerState::version).toArray(Integer[]::new)));
    replaceRules(tenant, newest.stream().filter(payer -> kept.contains(payer.payerId())).toList());
  }

  private void replaceRules(UUID tenant, List<PayerState> payers) {
    database.batchUpdate(
        "delete from payer_rule_ref where payer_id = ?",
        payers.stream().map(payer -> new Object[] {payer.payerId()}).toList());
    database.batchUpdate(
        """
        insert into payer_rule_ref
          (id, tenant_id, payer_id, effective, overpayment_days, omits_pr_in_reversal)
        values (?, ?, ?, daterange(?, ?, '[]'), ?, ?)
        """,
        payers.stream()
            .flatMap(
                payer ->
                    payer.rules().stream()
                        .map(
                            rule ->
                                new Object[] {
                                  rule.ruleId(),
                                  tenant,
                                  payer.payerId(),
                                  rule.firstDay(),
                                  rule.lastDay(),
                                  rule.overpaymentDays(),
                                  rule.omitsPatientShareInReversal()
                                }))
            .toList());
  }
}
