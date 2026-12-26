package io.claimbuoy.edi.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public record Reading(
    List<Interchange> interchanges,
    List<Answer> answers,
    List<ClaimAnswer> claims,
    int issues,
    boolean cut) {

  public record Interchange(
      String senderId,
      String receiverId,
      LocalDateTime createdAt,
      int controlNumber,
      boolean asksForAnswer,
      boolean accepted,
      List<Set> sets) {
    public Interchange {
      sets = List.copyOf(sets);
    }

    boolean hasBrokenClaimAnswer() {
      return sets.stream().anyMatch(set -> set.type().equals("277") && !set.accepted());
    }

    public boolean isBetween(Partner.Details partner) {
      return senderId.equals(partner.receiverId()) && receiverId.equals(partner.senderId());
    }
  }

  public record Set(
      int groupControl,
      String type,
      String control,
      String version,
      boolean accepted,
      List<String> issues) {
    public Set {
      issues = List.copyOf(issues);
    }
  }

  public record Answer(
      String kind, int controlNumber, String type, String set, String code, List<String> issues) {
    public Answer {
      issues = List.copyOf(issues);
    }
  }

  public record ClaimStatus(String category, String status, String entity) {}

  public record ClaimAnswer(
      String pcn, String payerClaimNumber, LocalDate date, List<ClaimStatus> statuses) {
    public ClaimAnswer {
      statuses = List.copyOf(statuses);
    }
  }

  public Reading {
    interchanges = List.copyOf(interchanges);
    answers = List.copyOf(answers);
    claims = List.copyOf(claims);
  }

  public Optional<RawFile.Reason> trouble(
      Partner.Details partner, java.util.Set<RawFile.Reason> waived) {
    if (cut) {
      return Optional.of(RawFile.Reason.TOO_MANY_PARTS);
    }
    if (interchanges.isEmpty()
        || !waived.contains(RawFile.Reason.UNREADABLE)
            && !interchanges.stream()
                .allMatch(one -> one.accepted() && !one.hasBrokenClaimAnswer())) {
      return Optional.of(RawFile.Reason.UNREADABLE);
    }
    if (!waived.contains(RawFile.Reason.WRONG_PARTNER)
        && !interchanges.stream().allMatch(one -> one.isBetween(partner))) {
      return Optional.of(RawFile.Reason.WRONG_PARTNER);
    }
    return Optional.empty();
  }
}
