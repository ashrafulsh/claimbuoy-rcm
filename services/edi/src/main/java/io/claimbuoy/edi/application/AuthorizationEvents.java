package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.AuthorizationFindings;
import java.util.List;
import java.util.UUID;

public interface AuthorizationEvents {

  record Answered(UUID authorization, UUID practice, AuthorizationFindings findings) {}

  void authorizations(List<Answered> answers);
}
