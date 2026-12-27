package io.claimbuoy.ledger.domain.posting;

import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

public record OurClaim(
    UUID id, UUID payer, UUID encounter, UUID patientAccount, List<OurLine> lines) {

  public record OurLine(
      UUID id,
      UUID chargeLine,
      int no,
      String code,
      List<String> modifiers,
      long chargeCents,
      long openCents,
      LocalDate serviceDate,
      boolean decided) {

    private static final int DIGITS = 36;
    private static final int HEX = 16;

    public OurLine {
      modifiers = List.copyOf(modifiers);
    }

    private OurLine after(Decided decided) {
      return new OurLine(
          id,
          chargeLine,
          no,
          code,
          modifiers,
          chargeCents,
          openCents - decided.closedCents(),
          serviceDate,
          true);
    }

    public String reference() {
      return new BigInteger(id.toString().replace("-", ""), HEX)
          .toString(DIGITS)
          .toUpperCase(Locale.ROOT);
    }
  }

  public OurClaim {
    lines = List.copyOf(lines);
  }

  public long openCents() {
    return lines.stream().mapToLong(OurLine::openCents).reduce(0, Math::addExact);
  }

  public OurClaim after(List<Decided> decisions) {
    Map<UUID, Decided> byLine =
        decisions.stream().collect(Collectors.toMap(one -> one.line().id(), Function.identity()));
    return new OurClaim(
        id,
        payer,
        encounter,
        patientAccount,
        lines.stream()
            .map(line -> byLine.containsKey(line.id()) ? line.after(byLine.get(line.id())) : line)
            .toList());
  }
}
