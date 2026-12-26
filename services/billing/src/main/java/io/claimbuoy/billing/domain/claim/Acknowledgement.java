package io.claimbuoy.billing.domain.claim;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public record Acknowledgement(
    SubmissionState says, boolean contradictsItself, List<String> unknown) {

  public Acknowledgement {
    unknown = List.copyOf(unknown);
  }

  public static Acknowledgement of(
      Collection<String> categories, Map<String, CategoryRole> roles, boolean hasPayerNumber) {
    Set<CategoryRole> given =
        categories.stream()
            .map(roles::get)
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(() -> EnumSet.noneOf(CategoryRole.class)));
    boolean isRejected = given.contains(CategoryRole.REJECTED);
    boolean isAccepted = given.contains(CategoryRole.ACCEPTED);
    SubmissionState says =
        isRejected
            ? SubmissionState.REJECTED
            : isAccepted
                ? hasPayerNumber ? SubmissionState.ACCEPTED_BY_PAYER : SubmissionState.ACCEPTED
                : given.isEmpty() ? SubmissionState.QUEUED : SubmissionState.SUBMITTED;
    return new Acknowledgement(
        says,
        isRejected && isAccepted,
        categories.stream().filter(one -> !roles.containsKey(one)).distinct().toList());
  }
}
