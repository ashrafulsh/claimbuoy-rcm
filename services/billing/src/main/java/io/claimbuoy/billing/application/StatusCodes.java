package io.claimbuoy.billing.application;

import static java.util.stream.Collectors.joining;

import io.claimbuoy.billing.application.ClaimAnswers.Status;
import io.claimbuoy.billing.application.CodeSetStore.Code;
import io.claimbuoy.billing.application.CodeSetStore.Meaning;
import io.claimbuoy.billing.domain.claim.CategoryRole;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

record StatusCodes(Map<Code, Meaning> meanings, Map<String, CategoryRole> roles) {

  static final int MOST_CODES = 20;

  private static final int LONGEST_REASON = 500;
  private static final int LONGEST_TASK = 200;

  static StatusCodes of(CodeSetStore codes, Stream<Status> said, LocalDate today) {
    Set<Code> asked = new HashSet<>();
    said.forEach(
        one -> {
          asked.add(one.group());
          asked.add(one.detail());
        });
    Map<Code, Meaning> meanings = codes.meanings(asked, today);
    Map<String, CategoryRole> roles = new HashMap<>();
    meanings.forEach(
        (code, meaning) -> {
          if (meaning.role() != null) {
            roles.put(code.code(), meaning.role());
          }
        });
    return new StatusCodes(meanings, roles);
  }

  String words(List<Status> statuses) {
    String words =
        statuses.stream()
            .limit(MOST_CODES)
            .map(
                one ->
                    Stream.of(one.group(), one.detail())
                        .filter(code -> !code.code().isEmpty())
                        .map(this::described)
                        .collect(joining(": ")))
            .distinct()
            .collect(joining("; "));
    return words.isEmpty() ? "The answer names no status." : reason(words);
  }

  private String described(Code code) {
    Meaning known = meanings.get(code);
    return known == null ? code.code() : known.description() + " (" + code.code() + ")";
  }

  static String unknown(Collection<String> categories) {
    return task(
        "No list of status groups has a meaning for "
            + String.join(", ", categories)
            + ". Read the answer and add the code.");
  }

  static String reason(String text) {
    return cut(text, LONGEST_REASON);
  }

  static String task(String text) {
    return cut(text, LONGEST_TASK);
  }

  private static String cut(String text, int most) {
    return text.length() > most ? text.substring(0, most - 1) + "…" : text;
  }
}
