package io.claimbuoy.billing.domain;

import java.util.regex.Pattern;

public final class Npi {

  public enum Fault {
    FORM("Write the 10 digits of the NPI."),
    CHECK_DIGIT("The check digit is wrong."),
    INVENTED("An NPI begins with 1 or 2. Invented numbers work only in a demo tenant.");

    private final String text;

    Fault(String text) {
      this.text = text;
    }

    public String text() {
      return text;
    }
  }

  private static final Pattern FORM = Pattern.compile("[0-9]{10}");
  private static final String PREFIX = "80840";

  private Npi() {}

  public static Fault fault(String npi, boolean demo) {
    if (npi == null || !FORM.matcher(npi).matches()) {
      return Fault.FORM;
    }
    if (sum(PREFIX + npi) % 10 != 0) {
      return Fault.CHECK_DIGIT;
    }
    return switch (npi.charAt(0)) {
      case '1', '2' -> null;
      case '9' -> demo ? null : Fault.INVENTED;
      default -> Fault.INVENTED;
    };
  }

  private static int sum(String digits) {
    int sum = 0;
    for (int fromRight = 0; fromRight < digits.length(); fromRight++) {
      int digit = digits.charAt(digits.length() - 1 - fromRight) - '0';
      int counted = fromRight % 2 == 0 ? digit : digit * 2;
      sum += counted > 9 ? counted - 9 : counted;
    }
    return sum;
  }
}
