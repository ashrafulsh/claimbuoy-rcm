package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.Line;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.platform.audit.NotAudited;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "it only looks up how a partner is reached")
final class Lines {

  private final PartnerStore partners;
  private final TransactionTemplate transaction;

  Lines(PartnerStore partners, TransactionTemplate transaction) {
    this.partners = partners;
    this.transaction = transaction;
  }

  Optional<Line> to(UUID partner) {
    return transaction.execute(
        status -> {
          Partner known = partners.find(partner).orElse(null);
          return known == null || known.details().status() != Partner.Status.ACTIVE
              ? Optional.empty()
              : Optional.of(Exchange.line(known, partners.secret(partner).orElseThrow()));
        });
  }
}
