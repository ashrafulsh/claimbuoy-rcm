package io.claimbuoy.billing.domain.claim;

import java.util.random.RandomGenerator;

public final class Pcn {

  private static final String SIGNS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
  private static final int LENGTH = 17;

  private Pcn() {}

  public static String next(RandomGenerator random) {
    StringBuilder pcn = new StringBuilder(LENGTH);
    while (pcn.length() < LENGTH) {
      pcn.append(SIGNS.charAt(random.nextInt(SIGNS.length())));
    }
    return pcn.toString();
  }
}
