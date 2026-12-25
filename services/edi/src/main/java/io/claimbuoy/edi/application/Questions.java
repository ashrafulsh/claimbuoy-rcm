package io.claimbuoy.edi.application;

import io.claimbuoy.x12.EligibilityQuestion;
import java.util.UUID;

public interface Questions {

  record Wish(UUID check, UUID practice, UUID payer, EligibilityQuestion question) {}

  Wish of(UUID check);
}
