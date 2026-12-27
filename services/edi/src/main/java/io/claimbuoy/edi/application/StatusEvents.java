package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.StatusFindings;
import java.util.UUID;

public interface StatusEvents {

  void reported(UUID inquiry, UUID claim, UUID practice, StatusFindings findings);
}
