package io.claimbuoy.edi.adapter.out.messaging;

import io.claimbuoy.edi.application.InquiryEvents;
import io.claimbuoy.edi.domain.Findings;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class InquiryMessages implements InquiryEvents {

  private record EligibilityAnswered(
      UUID checkId,
      Findings.State state,
      Findings.Trouble trouble,
      Long copayCents,
      BigDecimal coinsurance,
      Long deductibleTotalCents,
      Long deductibleLeftCents,
      LocalDate endedOn,
      boolean otherMember,
      boolean texts,
      List<String> refusals,
      List<Findings.Benefit> benefits) {}

  private final Outbox outbox;

  InquiryMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void answered(UUID check, UUID practice, Findings findings) {
    outbox.publish(
        List.of(
            new Message(
                "cb.edi.answer.v1",
                "EligibilityAnswered",
                check,
                practice,
                new EligibilityAnswered(
                    check,
                    findings.state(),
                    findings.trouble(),
                    findings.copayCents(),
                    findings.coinsurance(),
                    findings.deductibleTotalCents(),
                    findings.deductibleLeftCents(),
                    findings.endedOn(),
                    findings.otherMember(),
                    !findings.words().texts().isEmpty(),
                    findings.refusals(),
                    findings.benefits()))));
  }
}
