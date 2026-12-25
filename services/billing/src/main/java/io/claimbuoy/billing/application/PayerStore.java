package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.PayerRule;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayerStore {

  Payer add(
      String electronicId,
      String name,
      Payer.Kind kind,
      String claimFilingIndicator,
      boolean supportsAttachments);

  Optional<Payer> find(UUID id);

  Payer save(Payer changed);

  List<Payer> after(String electronicId, String text, int most);

  List<PayerRule> rules(UUID payer);

  PayerRule addRule(UUID payer, Days effective, PayerRule.Terms terms);

  PayerRule saveRule(UUID payer, PayerRule changed);
}
