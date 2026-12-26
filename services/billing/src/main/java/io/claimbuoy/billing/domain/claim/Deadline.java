package io.claimbuoy.billing.domain.claim;

import io.claimbuoy.billing.domain.PayerRule.FilingUnit;
import java.time.LocalDate;

public record Deadline(Kind kind, LocalDate due, Basis basis) {

  public enum Kind {
    FILING_ORIGINAL,
    FILING_CORRECTED
  }

  public enum State {
    OPEN,
    MET,
    MISSED,
    CANCELLED
  }

  public record Basis(LocalDate from, FilingUnit unit, int value) {}

  public static Deadline filing(LocalDate service, FilingUnit unit, int value) {
    return of(Kind.FILING_ORIGINAL, new Basis(service, unit, value));
  }

  public static Deadline correction(LocalDate firstAnswer, int days) {
    return of(Kind.FILING_CORRECTED, new Basis(firstAnswer, FilingUnit.DAY, days));
  }

  public static LocalDate metOn(LocalDate said, LocalDate sent, LocalDate received) {
    return said == null || said.isBefore(sent) || said.isAfter(received) ? received : said;
  }

  private static Deadline of(Kind kind, Basis basis) {
    return new Deadline(kind, basis.unit().last(basis.from(), basis.value()), basis);
  }
}
