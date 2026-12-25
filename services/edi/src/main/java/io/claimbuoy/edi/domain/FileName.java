package io.claimbuoy.edi.domain;

public final class FileName {

  private static final int LONGEST = 200;

  private FileName() {}

  public static String shown(String given) {
    String plain =
        given == null ? "" : given.replaceAll("[\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}]", "?").strip();
    return plain.isEmpty()
        ? "(no name)"
        : plain.substring(
            0,
            plain.offsetByCodePoints(
                0, Math.min(LONGEST, plain.codePointCount(0, plain.length()))));
  }
}
