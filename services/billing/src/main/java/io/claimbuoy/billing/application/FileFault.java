package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimStore.Omission;
import io.claimbuoy.billing.application.ClaimStore.Reject;
import io.claimbuoy.billing.application.Submissions.Left;
import io.claimbuoy.billing.domain.claim.RejectStage;
import io.claimbuoy.billing.domain.scrub.ScrubRule.Target;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FileFault {

  private static final Pattern LINE = Pattern.compile("^lines\\[([0-9]{1,2})]");
  private static final int MOST = 60;
  private static final Map<String, String> WORDS =
      Map.of(
          "DELIMITER", "it holds one of the signs * : ^ ~",
          "CHARACTER", "it holds a sign that a claim file cannot carry",
          "EMPTY", "it is empty",
          "TOO_SHORT", "it is too short",
          "TOO_LONG", "it is too long",
          "TOO_MANY", "there are too many",
          "AMOUNT", "the amount cannot be right",
          "NUMBER", "the number cannot be right");

  private FileFault() {}

  static Omission of(Left left) {
    Matcher line = LINE.matcher(field(left));
    return new Omission(
        left.submission(),
        line.find() ? Integer.parseInt(line.group(1)) + 1 : null,
        words(left),
        Map.of("field", field(left), "code", code(left), "target", target(field(left)).name()));
  }

  static String words(Left left) {
    return "The claim file cannot carry %s: %s."
        .formatted(field(left), WORDS.getOrDefault(code(left), code(left)));
  }

  static Reject reject(Left left) {
    return new Reject(RejectStage.FILE, List.of(field(left) + ":" + code(left)), words(left));
  }

  private static String field(Left left) {
    return shortened(left.field());
  }

  private static String code(Left left) {
    return shortened(left.code());
  }

  private static String shortened(String text) {
    if (text == null || text.isBlank()) {
      return "?";
    }
    return text.length() > MOST ? text.substring(0, MOST) : text;
  }

  private static Target target(String field) {
    return switch (field.split("[.\\[]", 2)[0]) {
      case "patient" -> Target.PATIENT;
      case "coverage", "subscriber" -> Target.COVERAGE;
      case "priorAuthorization" -> Target.AUTHORIZATION;
      case "diagnoses" -> Target.DIAGNOSES;
      case "lines" -> Target.LINE;
      default -> Target.VISIT;
    };
  }
}
