package io.claimbuoy.platform.web;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

public final class EntityTags {

  private static final Pattern TAG = Pattern.compile("\"(\\d{1,9})\"");

  private EntityTags() {}

  public static String of(int version) {
    return "\"" + version + "\"";
  }

  public static void require(String ifMatch, int current) {
    if (ifMatch == null || ifMatch.isBlank()) {
      throw Problems.refusal(
          HttpStatus.PRECONDITION_REQUIRED,
          "if-match-missing",
          "Send the ETag of what you read in the header If-Match.");
    }
    Matcher tag = TAG.matcher(ifMatch);
    if (!tag.matches() || Integer.parseInt(tag.group(1)) != current) {
      ErrorResponseException stale = stale();
      stale.getBody().setProperty("currentVersion", current);
      throw stale;
    }
  }

  public static ErrorResponseException stale() {
    return Problems.refusal(
        HttpStatus.PRECONDITION_FAILED,
        "changed-meanwhile",
        "Somebody changed this in the meantime. Load the newer version, then repeat your change.");
  }
}
