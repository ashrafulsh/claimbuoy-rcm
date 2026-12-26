package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public record SentClaim(String memberId, String pcn, String frequency, long chargeCents) {

  private static final int ELEMENTS = 3;
  private static final int COMPONENTS = 104;
  private static final int SEGMENTS = 105;
  private static final int LONGEST_MEMBER = 80;
  private static final int LONGEST_PCN = 38;
  private static final String SUBSCRIBER = "22";

  public static List<SentClaim> read(byte[] body) {
    String text = new String(body, ISO_8859_1);
    String elements = quoted(text.charAt(ELEMENTS));
    String components = quoted(text.charAt(COMPONENTS));
    List<SentClaim> claims = new ArrayList<>();
    String member = "";
    for (String segment : text.split(quoted(text.charAt(SEGMENTS)))) {
      String[] parts = segment.strip().split(elements, -1);
      if (parts[0].equals("HL") && parts.length > 3 && parts[3].equals(SUBSCRIBER)) {
        member = "";
      } else if (parts[0].equals("NM1")
          && parts.length > 9
          && parts[1].equals("IL")
          && member.isEmpty()) {
        member = parts[9];
      } else if (parts[0].equals("CLM") && parts.length > 5) {
        add(claims, member, parts, parts[5].split(components, -1));
      }
    }
    return claims;
  }

  private static void add(List<SentClaim> claims, String member, String[] parts, String[] place) {
    if (place.length < 3 || !parts[2].matches("[0-9]{1,16}([.][0-9]{1,2})?")) {
      return;
    }
    long cents = new BigDecimal(parts[2]).movePointRight(2).longValueExact();
    SentClaim claim = new SentClaim(member, parts[1], place[2], cents);
    if (claim.isWhole()) {
      claims.add(claim);
    }
  }

  private boolean isWhole() {
    return !memberId.isBlank()
        && memberId.length() <= LONGEST_MEMBER
        && !pcn.isBlank()
        && pcn.length() <= LONGEST_PCN
        && frequency.matches("[0-9]");
  }

  private static String quoted(char separator) {
    return Pattern.quote(String.valueOf(separator));
  }

  @Override
  public String toString() {
    return "SentClaim[" + pcn + "]";
  }
}
