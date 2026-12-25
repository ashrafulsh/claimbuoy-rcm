package io.claimbuoy.payersim.domain;

import java.util.ArrayList;
import java.util.List;

public record Ruling(State state, String number, List<Integer> units) {

  public enum State {
    APPROVED,
    PARTIAL,
    DENIED,
    PENDED
  }

  public Ruling {
    units = List.copyOf(units);
  }

  public static Ruling on(Asked asked, String number) {
    int scenario = Scenario.of(asked.memberId());
    List<Integer> units =
        new ArrayList<>(asked.services().stream().map(Asked.Service::units).toList());
    if (scenario == Scenario.NOT_COVERED) {
      units.replaceAll(all -> 0);
    } else if (scenario == Scenario.GIVES_LESS) {
      units.set(units.size() - 1, units.getLast() - 1);
    }
    boolean givesNothing = units.stream().allMatch(given -> given == 0);
    State state =
        givesNothing
            ? State.DENIED
            : scenario == Scenario.GIVES_LESS ? State.PARTIAL : State.APPROVED;
    return new Ruling(state, givesNothing ? "" : number, units);
  }

  public static Ruling later() {
    return new Ruling(State.PENDED, "", List.of());
  }
}
