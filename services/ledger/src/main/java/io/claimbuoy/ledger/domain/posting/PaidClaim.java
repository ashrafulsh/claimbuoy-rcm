package io.claimbuoy.ledger.domain.posting;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public record PaidClaim(
    String pcn,
    String payerClaimNumber,
    String status,
    long chargeCents,
    long paidCents,
    boolean held,
    List<Adjustment> adjustments,
    List<PaidLine> lines) {

  private static final String REVERSAL = "22";

  public record Adjustment(String group, String reason, long amountCents) {

    String code() {
      return group + " " + reason;
    }
  }

  public record PaidLine(
      int lineNumber,
      String lineRef,
      String code,
      List<String> modifiers,
      long chargeCents,
      long paidCents,
      List<Adjustment> adjustments) {

    public PaidLine {
      modifiers = List.copyOf(modifiers);
      adjustments = List.copyOf(adjustments);
    }

    private PaidLine pointingAt(String reference) {
      return reference == null
          ? this
          : new PaidLine(
              lineNumber, reference, code, modifiers, chargeCents, paidCents, adjustments);
    }

    private boolean addsUp() {
      return Math.subtractExact(chargeCents, sum(adjustments)) == paidCents;
    }
  }

  public PaidClaim {
    adjustments = List.copyOf(adjustments);
    lines = List.copyOf(lines);
  }

  public PaidClaim pointingAt(Map<Integer, String> references) {
    return new PaidClaim(
        pcn,
        payerClaimNumber,
        status,
        chargeCents,
        paidCents,
        held,
        adjustments,
        IntStream.range(0, lines.size())
            .mapToObj(at -> lines.get(at).pointingAt(references.get(at + 1)))
            .toList());
  }

  public boolean isReversal() {
    return status.equals(REVERSAL);
  }

  boolean addsUp() {
    long paid = lines.stream().mapToLong(PaidLine::paidCents).reduce(0, Math::addExact);
    return lines.stream().allMatch(PaidLine::addsUp)
        && Math.subtractExact(paid, sum(adjustments)) == paidCents;
  }

  public Stream<Adjustment> all() {
    return Stream.concat(
        adjustments.stream(), lines.stream().flatMap(line -> line.adjustments().stream()));
  }

  private static long sum(List<Adjustment> adjustments) {
    return adjustments.stream().mapToLong(Adjustment::amountCents).reduce(0, Math::addExact);
  }
}
