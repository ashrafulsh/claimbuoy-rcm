package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.PriorAuth.State;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AuthStateTest {

  @ParameterizedTest
  @CsvSource({
    "DRAFT,SENT",
    "SENT,APPROVED;PARTIAL;DENIED;PENDED;FAILED",
    "PENDED,APPROVED;PARTIAL;DENIED",
    "APPROVED,EXPIRED;USED_UP;CANCELLED",
    "PARTIAL,EXPIRED;USED_UP;CANCELLED",
    "DENIED,",
    "FAILED,",
    "EXPIRED,",
    "USED_UP,",
    "CANCELLED,"
  })
  void onlyTheseChangesAreAllowed(State from, String allowed) {
    Set<String> next = allowed == null ? Set.of() : Set.of(allowed.split(";"));

    for (State to : State.values()) {
      assertThat(from.canBecome(to)).as("%s to %s", from, to).isEqualTo(next.contains(to.name()));
    }
  }
}
