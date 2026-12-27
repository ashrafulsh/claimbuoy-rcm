package io.claimbuoy.payersim.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

public final class PriceBook {

  private static final BigDecimal UNKNOWN = new BigDecimal("0.60");
  private static final int COLUMNS = 9;

  private record Row(
      String npi,
      String payer,
      String code,
      String modifier,
      String method,
      BigDecimal amount,
      BigDecimal factor,
      boolean isCapped,
      List<BigDecimal> steps) {

    static Row of(String line) {
      String[] cells = line.split(",", COLUMNS);
      return new Row(
          cells[0],
          cells[1],
          cells[2],
          cells[3],
          cells[4],
          number(cells[5], BigDecimal.ZERO),
          percent(cells[6]),
          cells[7].equals("yes"),
          cells[8].isEmpty()
              ? List.of()
              : Arrays.stream(cells[8].split("[|]")).map(Row::percent).toList());
    }

    private static BigDecimal number(String cell, BigDecimal other) {
      return cell.isEmpty() ? other : new BigDecimal(cell);
    }

    private static BigDecimal percent(String cell) {
      return number(cell, new BigDecimal(100)).movePointLeft(2);
    }

    private boolean fits(Bill bill, Bill.Line line) {
      return npi.equals(bill.npi())
          && payer.equals(bill.payer())
          && (code.equals("*") || code.equals(line.code()))
          && (modifier.isEmpty() || line.modifiers().contains(modifier));
    }

    private int exactness() {
      return (code.equals("*") ? 0 : 2) + (modifier.isEmpty() ? 0 : 1);
    }

    private BigDecimal price(Bill.Line line) {
      BigDecimal units = BigDecimal.valueOf(line.units());
      return switch (method) {
        case "CHARGE" -> BigDecimal.valueOf(line.chargeCents(), 2).multiply(factor);
        case "FLAT" -> amount.multiply(units);
        default -> amount.multiply(factor).multiply(units);
      };
    }
  }

  private final List<Row> rows;

  private PriceBook(List<Row> rows) {
    this.rows = rows;
  }

  public static PriceBook of(String csv) {
    return new PriceBook(csv.lines().skip(1).filter(line -> !line.isBlank()).map(Row::of).toList());
  }

  public List<Long> allowed(Bill bill) {
    List<Bill.Line> lines = bill.lines();
    List<Optional<Row>> found =
        lines.stream()
            .map(
                line ->
                    rows.stream()
                        .filter(row -> row.fits(bill, line))
                        .max(Comparator.comparingInt(Row::exactness)))
            .toList();
    List<BigDecimal> prices = new ArrayList<>();
    for (int at = 0; at < lines.size(); at++) {
      Bill.Line line = lines.get(at);
      prices.add(
          found
              .get(at)
              .map(row -> row.price(line))
              .orElseGet(() -> BigDecimal.valueOf(line.chargeCents(), 2).multiply(UNKNOWN)));
    }
    List<Integer> dearestFirst =
        IntStream.range(0, lines.size())
            .filter(at -> found.get(at).isPresent() && !found.get(at).get().steps().isEmpty())
            .boxed()
            .sorted(Comparator.<Integer, BigDecimal>comparing(prices::get).reversed())
            .toList();
    for (int rank = 0; rank < dearestFirst.size(); rank++) {
      int at = dearestFirst.get(rank);
      List<BigDecimal> steps = found.get(at).get().steps();
      prices.set(at, prices.get(at).multiply(steps.get(Math.min(rank, steps.size() - 1))));
    }
    return IntStream.range(0, lines.size())
        .mapToObj(
            at -> {
              long cents = cents(prices.get(at));
              boolean isCapped = found.get(at).map(Row::isCapped).orElse(true);
              return isCapped ? Math.min(cents, lines.get(at).chargeCents()) : cents;
            })
        .toList();
  }

  static long cents(BigDecimal dollars) {
    return dollars.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
  }
}
