package io.claimbuoy.edi.application;

import io.claimbuoy.x12.Claim;
import java.util.List;
import java.util.UUID;

public interface SubmissionContents {

  record Leaving(UUID submission, UUID claim, int seq, String frequency, Claim content) {}

  record Part(UUID practice, String submitter, List<Leaving> claims, UUID next) {
    public Part {
      claims = List.copyOf(claims);
    }
  }

  Part of(UUID batch, UUID after);
}
