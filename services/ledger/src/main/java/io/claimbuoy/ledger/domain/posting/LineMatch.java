package io.claimbuoy.ledger.domain.posting;

import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

final class LineMatch {

  private LineMatch() {}

  static Optional<List<OurLine>> of(List<PaidLine> paid, List<OurLine> ours) {
    List<OurLine> found = new ArrayList<>();
    for (PaidLine line : paid) {
      only(ours, our -> our.reference().equals(line.lineRef()))
          .or(() -> only(ours, our -> our.no() == line.lineNumber() && isSameCode(our, line)))
          .or(() -> only(ours, our -> isSameService(our, line)))
          .ifPresent(found::add);
    }
    boolean isWhole =
        !paid.isEmpty()
            && found.size() == paid.size()
            && new HashSet<>(found).size() == found.size();
    return isWhole ? Optional.of(found) : Optional.empty();
  }

  private static boolean isSameCode(OurLine our, PaidLine line) {
    return our.code().equals(line.code());
  }

  private static boolean isSameService(OurLine our, PaidLine line) {
    return isSameCode(our, line)
        && our.modifiers().equals(line.modifiers())
        && our.chargeCents() == line.chargeCents();
  }

  private static Optional<OurLine> only(List<OurLine> ours, Predicate<OurLine> wanted) {
    List<OurLine> found = ours.stream().filter(wanted).toList();
    return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
  }
}
