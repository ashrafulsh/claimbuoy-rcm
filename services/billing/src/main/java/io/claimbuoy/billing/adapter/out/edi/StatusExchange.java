package io.claimbuoy.billing.adapter.out.edi;

import io.claimbuoy.billing.application.PayerDesk.Silent;
import io.claimbuoy.billing.application.StatusDesk;
import io.claimbuoy.billing.domain.claim.StatusInquiry;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Source;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class StatusExchange implements StatusDesk {

  private record Wish(UUID inquiryId, UUID claimId, String trace) {

    static Wish of(StatusInquiry inquiry) {
      return new Wish(inquiry.id(), inquiry.claim(), inquiry.trace());
    }
  }

  private final RestClient waiting;
  private final Outbox outbox;

  StatusExchange(
      ExchangeLine line, @Value("${claimbuoy.live-patience}") Duration patience, Outbox outbox) {
    this.waiting = line.waitingAt("/internal/v1/status-inquiries", patience);
    this.outbox = outbox;
  }

  @Override
  public Findings ask(StatusInquiry inquiry) {
    try {
      return waiting.post().body(Wish.of(inquiry)).retrieve().requiredBody(Findings.class);
    } catch (RestClientException silent) {
      throw new Silent(silent);
    }
  }

  @Override
  public void askLater(List<StatusInquiry> inquiries) {
    outbox.enqueue(
        inquiries.stream()
            .map(
                inquiry ->
                    new Message(
                            "cb.edi.inquiry",
                            "CheckClaimStatus",
                            inquiry.id(),
                            inquiry.practice(),
                            Wish.of(inquiry))
                        .withPriority(
                            inquiry.source() == Source.PERSON
                                ? ExchangeDesk.A_PERSON_WAITS
                                : ExchangeDesk.NOBODY_WAITS))
            .toList());
  }
}
