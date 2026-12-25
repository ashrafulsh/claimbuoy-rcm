package io.claimbuoy.billing.adapter.out.messaging;

import io.claimbuoy.billing.application.ReferenceEvents;
import io.claimbuoy.billing.domain.AdjustmentGroup;
import io.claimbuoy.billing.domain.AdjustmentRole;
import io.claimbuoy.billing.domain.AdjustmentRole.Mapping;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.billing.domain.Tenant;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class ReferenceMessages implements ReferenceEvents {

  private static final String TOPIC = "cb.billing.reference.v1";
  private static final int NEW = 0;

  private record TenantChanged(Tenant.Status status, int version) {}

  private record PracticeChanged(
      UUID practiceId, String code, String name, String npi, String timeZone, int version) {}

  private record RuleState(
      UUID ruleId,
      LocalDate firstDay,
      LocalDate lastDay,
      Integer overpaymentDays,
      boolean omitsPatientShareInReversal) {}

  private record PayerChanged(
      UUID payerId,
      String electronicId,
      String name,
      Payer.Kind kind,
      Payer.Status status,
      List<RuleState> rules,
      int version) {}

  private record RoleMapChanged(
      UUID mappingId,
      UUID payerId,
      AdjustmentGroup group,
      String reasonCode,
      AdjustmentRole role,
      int version) {}

  private final Outbox outbox;

  ReferenceMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void changed(Tenant tenant) {
    publish("TenantChanged", tenant.id(), null, new TenantChanged(tenant.status(), NEW));
  }

  @Override
  public void changed(Practice practice) {
    publish(
        "PracticeChanged",
        practice.id(),
        practice.id(),
        new PracticeChanged(
            practice.id(),
            practice.code(),
            practice.name(),
            practice.npi(),
            practice.timeZone(),
            practice.version()));
  }

  @Override
  public void changed(Payer payer, List<PayerRule> rules) {
    publish(
        "PayerChanged",
        payer.id(),
        null,
        new PayerChanged(
            payer.id(),
            payer.electronicId(),
            payer.name(),
            payer.kind(),
            payer.status(),
            rules.stream()
                .map(
                    rule ->
                        new RuleState(
                            rule.id(),
                            rule.effective().first(),
                            rule.effective().last(),
                            rule.terms().overpaymentDays(),
                            rule.terms().omitsPatientShareInReversal()))
                .toList(),
            payer.version()));
  }

  @Override
  public void changed(Mapping mapping) {
    publish(
        "RoleMapChanged",
        mapping.id(),
        null,
        new RoleMapChanged(
            mapping.id(),
            mapping.payerId(),
            mapping.group(),
            mapping.reasonCode(),
            mapping.role(),
            mapping.version()));
  }

  private void publish(String type, UUID entity, UUID practice, Object payload) {
    outbox.publish(List.of(new Message(TOPIC, type, entity, practice, payload)));
  }
}
