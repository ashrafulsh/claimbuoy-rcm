package io.claimbuoy.payersim.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Scenario {

  public static final int DEDUCTIBLE = 2;
  public static final int REFUSED_AT_FIRST = 4;
  public static final int NO_AUTHORIZATION = 5;
  public static final int FILED_LATE = 6;
  public static final int DUPLICATE = 7;
  public static final int GIVES_LESS = 8;
  public static final int PAYS_TOO_LITTLE = 9;
  public static final int CORRECTS = 10;
  public static final int TAKES_BACK_LATER = 11;
  public static final int DECIDES_LATER = 13;
  public static final int BUNDLES = 14;
  public static final int DOES_NOT_BALANCE = 15;
  public static final int SENDS_TWICE = 16;
  public static final int SPLITS = 17;
  public static final int ALL_TO_THE_PATIENT = 18;
  public static final int NOT_COVERED = 19;
  public static final int NO_ANSWER_IN_TIME = 20;

  private static final Pattern END = Pattern.compile("(0[1-9]|1[0-9]|20)$");

  private Scenario() {}

  public static int of(String memberId) {
    Matcher end = END.matcher(memberId);
    return end.find() ? Integer.parseInt(end.group()) : 1;
  }
}
