package io.claimbuoy.edi.application;

import io.claimbuoy.x12.AuthorizationRequest;
import java.util.UUID;

public interface AuthorizationQuestions {

  enum Route {
    X12_278,
    FHIR
  }

  record Asked(UUID practice, UUID payer, Route route, AuthorizationRequest request) {}

  Asked authorization(UUID id);
}
