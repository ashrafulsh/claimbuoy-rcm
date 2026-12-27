package io.claimbuoy.edi.application;

import io.claimbuoy.x12.StatusQuestion;
import java.util.UUID;

public interface StatusQuestions {

  record Asked(UUID practice, UUID payer, StatusQuestion question) {}

  Asked status(UUID inquiry);
}
