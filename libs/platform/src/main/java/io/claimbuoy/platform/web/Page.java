package io.claimbuoy.platform.web;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

public record Page<T>(List<T> items, String next) {

  private static final int USUAL = 25;
  private static final int MOST = 100;

  public static int size(Integer limit) {
    int size = limit == null ? USUAL : limit;
    if (size < 1 || size > MOST) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "limit-invalid", "A page has 1 to 100 entries.");
    }
    return size;
  }

  public static String after(String cursor) {
    try {
      return cursor == null
          ? ""
          : new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException wrong) {
      throw wrongCursor();
    }
  }

  public static UUID afterId(String cursor) {
    String after = after(cursor);
    try {
      return after.isEmpty() ? null : UUID.fromString(after);
    } catch (IllegalArgumentException wrong) {
      throw wrongCursor();
    }
  }

  public static ErrorResponseException wrongCursor() {
    return Problems.refusal(
        HttpStatus.BAD_REQUEST,
        "cursor-invalid",
        "This page mark does not belong to this list. Start again from the first page.");
  }

  public static <T> Page<T> of(List<T> oneMoreThanAsked, int size, Function<T, String> position) {
    if (oneMoreThanAsked.size() <= size) {
      return new Page<>(oneMoreThanAsked, null);
    }
    List<T> items = oneMoreThanAsked.subList(0, size);
    return new Page<>(
        items,
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(position.apply(items.getLast()).getBytes(StandardCharsets.UTF_8)));
  }
}
