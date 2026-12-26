package io.claimbuoy.billing.domain.scrub;

final class Mask {

  private Mask() {}

  static boolean covers(String mask, String text) {
    int at = 0;
    int read = 0;
    int star = -1;
    int retry = 0;
    while (read < text.length()) {
      if (at < mask.length() && mask.charAt(at) == '*') {
        star = at++;
        retry = read;
      } else if (at < mask.length()
          && (mask.charAt(at) == '?' || mask.charAt(at) == text.charAt(read))) {
        at++;
        read++;
      } else if (star >= 0) {
        at = star + 1;
        read = ++retry;
      } else {
        return false;
      }
    }
    while (at < mask.length() && mask.charAt(at) == '*') {
      at++;
    }
    return at == mask.length();
  }
}
