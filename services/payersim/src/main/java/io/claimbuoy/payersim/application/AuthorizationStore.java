package io.claimbuoy.payersim.application;

import io.claimbuoy.payersim.domain.Asked;
import io.claimbuoy.payersim.domain.Ruling;
import java.time.Instant;
import java.util.List;

public interface AuthorizationStore {

  enum Route {
    X12_278,
    FHIR
  }

  record Known(
      String trace,
      Route route,
      String memberId,
      String services,
      Ruling.State state,
      String number,
      Instant at) {}

  boolean keep(String partner, Route route, Asked asked, Ruling.State state, Instant pendedUntil);

  Known known(String partner, String trace, Instant now);

  List<Known> last(String partner, Instant now);

  int decideNow(String partner, Instant now);
}
