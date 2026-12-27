package io.claimbuoy.ledger.domain.posting;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

final class Spread {

  private Spread() {}

  static List<Long> over(long cents, List<Long> weights) {
    if (cents == 0) {
      return weights.stream().map(weight -> 0L).toList();
    }
    BigInteger all =
        weights.stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::add);
    BigInteger amount = BigInteger.valueOf(cents).abs();
    List<Long> parts = new ArrayList<>();
    List<BigInteger> remainders = new ArrayList<>();
    long left = amount.longValueExact();
    for (long weight : weights) {
      BigInteger[] share = amount.multiply(BigInteger.valueOf(weight)).divideAndRemainder(all);
      parts.add(share[0].longValueExact());
      remainders.add(share[1]);
      left -= share[0].longValueExact();
    }
    IntStream.range(0, parts.size())
        .boxed()
        .sorted(Comparator.comparing(remainders::get, Comparator.reverseOrder()))
        .limit(left)
        .forEach(at -> parts.set(at, parts.get(at) + 1));
    return parts.stream().map(part -> part * Long.signum(cents)).toList();
  }
}
