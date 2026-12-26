package io.claimbuoy.payersim.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Scenario {

  public static final int REFUSED_AT_FIRST = 4;
  public static final int GIVES_LESS = 8;
  public static final int DECIDES_LATER = 13;
  public static final int NOT_COVERED = 19;
  public static final int NO_ANSWER_IN_TIME = 20;

  private static final Pattern END = Pattern.compile("(0[1-9]|1[0-9]|20)$");

  private Scenario() {}

  public static int of(String memberId) {
    Matcher end = END.matcher(memberId);
    return end.find() ? Integer.parseInt(end.group()) : 1;
  }
}
