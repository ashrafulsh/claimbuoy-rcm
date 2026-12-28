package io.claimbuoy.ledger.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class LineUndo {

  private record Place(Account account, UUID payer) {

    static Place of(JournalLine line) {
      return new Place(
          line.account(), line.account() == Account.AR_INSURANCE ? line.about().payer() : null);
    }
  }

  private LineUndo() {}

  public static List<Move> of(
      UUID chargeLine, UUID payer, List<JournalLine> posted, List<Move> newerOldestFirst) {
    Set<Place> places =
        posted.stream()
            .filter(line -> chargeLine.equals(line.about().chargeLine()))
            .filter(line -> line.cents() > 0)
            .filter(
                line ->
                    line.account() == Account.AR_PATIENT || line.account() == Account.AR_INSURANCE)
            .map(Place::of)
            .collect(Collectors.toCollection(HashSet::new));
    places.add(new Place(Account.AR_INSURANCE, payer));
    List<Move> marked = new ArrayList<>();
    for (Move move : newerOldestFirst) {
      if (move.isCredit()) {
        marked.add(move);
      } else if (move.lines().stream()
          .anyMatch(line -> line.cents() < 0 && places.contains(Place.of(line)))) {
        marked.add(move);
        move.lines().stream().filter(line -> line.cents() > 0).map(Place::of).forEach(places::add);
      }
    }
    return marked.reversed();
  }
}
