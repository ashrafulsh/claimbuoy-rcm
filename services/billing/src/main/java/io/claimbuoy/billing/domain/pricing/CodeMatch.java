package io.claimbuoy.billing.domain.pricing;

import java.util.List;
import java.util.regex.Pattern;

public record CodeMatch(List<String> masks) {

  private static final Pattern MASK = Pattern.compile("[A-Z0-9.-]{1,20}|[A-Z0-9.-]{0,19}\\*");

  public CodeMatch {
    masks = List.copyOf(masks);
    if (masks.isEmpty() || !masks.stream().allMatch(CodeMatch::isMask)) {
      throw new IllegalArgumentException("a term covers codes, beginnings of codes with *, or *");
    }
  }

  public static boolean isMask(String mask) {
    return mask != null && MASK.matcher(mask).matches();
  }

  public boolean covers(String code) {
    return masks.stream()
        .anyMatch(
            mask ->
                mask.endsWith("*")
                    ? code.startsWith(mask.substring(0, mask.length() - 1))
                    : code.equals(mask));
  }
}
