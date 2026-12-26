package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;

public class Voids {

  private final Encounters encounters;
  private final JournalDesk journal;

  public Voids(Encounters encounters, JournalDesk journal) {
    this.encounters = encounters;
    this.journal = journal;
  }

  public Encounter makeVoid(UUID id, String ifMatch, String reason) {
    encounters.requireMayVoid(id, ifMatch, reason);
    requireNoMoney(id);
    return encounters.makeVoid(id, ifMatch, reason);
  }

  public Encounter agree(UUID id, String ifMatch) {
    encounters.requireMayAgree(id, ifMatch);
    requireNoMoney(id);
    return encounters.agreeToVoid(id, ifMatch);
  }

  private void requireNoMoney(UUID id) {
    JournalDesk.Answer answer = journal.mayVoid(id);
    if (!answer.allowed()) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "visit-has-money",
          "Money was booked on this visit. Take it back first: " + words(answer.standing()) + ".");
    }
  }

  private static String words(List<String> kinds) {
    return kinds.isEmpty()
        ? "look at its balance"
        : String.join(", ", kinds).toLowerCase(Locale.ROOT).replace('_', ' ');
  }
}
