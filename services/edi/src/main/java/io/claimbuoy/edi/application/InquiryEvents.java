package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.Findings;
import java.util.UUID;

public interface InquiryEvents {

  void answered(UUID check, UUID practice, Findings findings);
}
